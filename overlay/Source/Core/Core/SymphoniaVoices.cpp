// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaVoices.h"

#include <algorithm>
#include <array>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <vector>

#include "Common/Config/Config.h"
#include "Common/Logging/Log.h"
#include "Common/StringUtil.h"
#include "Common/Swap.h"
#include "Core/Config/StaticRecompSettings.h"
#include "Core/Core.h"
#include "Core/HW/Memmap.h"
#include "Core/Symphonia.h"
#include "Core/System.h"
#include "DiscIO/VolumeDisc.h"

namespace SymphoniaVoices
{
namespace
{
// Behind the end of every GameCube disc. The game keeps offsets in 32 bits, which leaves room for a whole one.
constexpr u64 START = 0x60000000, DISC_SIZE = 0x57058000;
// All four discs have all of them.
constexpr std::array<const char*, 13> PATHS = {
    "cv/cht_disc_1.afs", "cv/cht_disc_2.afs", "cv/cht_common.afs",  // the lines of the skits
    "btl/btlvoice.afs",                                             // the lines in battles
    "btl/v_01_llo.snd",  "btl/v_02_col.snd",  "btl/v_03_gen.snd",   // the party's short cries
    "btl/v_04_ref.snd",  "btl/v_05_shi.snd",  "btl/v_06_zel.snd",
    "btl/v_07_pre.snd",  "btl/v_08_reg.snd",  "btl/v_09_kra.snd"};
constexpr size_t LINES = 3, CRIES = 4;

struct Place
{
  u32 offset = 0;
  u32 size = 0;
  bool operator==(const Place&) const = default;
};
struct Entry
{
  u32 index = 0;  // in the disc's file table
  Place place;
};
using Entries = std::array<Entry, PATHS.size()>;
// How the game keeps the contents of an archive: the first block and the length of each file in blocks, 16 bits each
using Index = std::vector<u8>;

struct Bank
{
  u32 offset = 0;
  std::vector<u8> head;  // everything before the sound data
};
struct Battle
{
  Index index;
  std::vector<Bank> banks;
};

// Written with the drive idle or from the CPU thread
std::mutex s_mutex;
Entries s_usa{};
bool s_usa_found = false;
Battle s_usa_battle;
std::shared_ptr<DiscIO::Volume> s_japanese;
std::vector<Bank> s_japanese_banks;

u32 ReadU32(const u8* at)
{
  return Common::swap32(at);
}

void WriteU32(u8* at, u32 value)
{
  value = Common::swap32(value);
  std::copy_n(reinterpret_cast<const u8*>(&value), sizeof(value), at);
}

// Looks the files up in the disc's file table, whose order is the same in the game's memory.
bool FindFiles(const DiscIO::Volume& disc, Entries& entries)
{
  const auto at = disc.ReadSwapped<u32>(0x424, DiscIO::PARTITION_NONE);
  const auto size = disc.ReadSwapped<u32>(0x428, DiscIO::PARTITION_NONE);
  if (!at || !size || *size < 12 || *size > 0x100000)
    return false;
  std::vector<u8> table(*size);
  if (!disc.Read(*at, *size, table.data(), DiscIO::PARTITION_NONE))
    return false;
  const u32 count = ReadU32(&table[8]);
  if (count > *size / 12)
    return false;
  size_t found = 0;
  std::string folder;
  u32 folder_end = 0;
  for (u32 i = 1; i < count; ++i)
  {
    const u8* const entry = &table[i * 12];
    const u32 name_at = count * 12 + (ReadU32(entry) & 0xFFFFFF);
    if (name_at >= *size)
      return false;
    const auto name_end = std::find(table.begin() + name_at, table.end(), u8{0});
    // The Japanese disc has the folders in capitals.
    std::string name(table.begin() + name_at, name_end);
    Common::ToLower(&name);
    if (i >= folder_end)
      folder.clear();
    if (entry[0] != 0)
    {
      // The files are in a folder at the top. Deeper ones get a name that matches nothing.
      folder += name + '/';
      folder_end = std::max(folder_end, ReadU32(entry + 8));
      continue;
    }
    const auto path = std::find(PATHS.begin(), PATHS.end(), folder + name);
    const Place place = {ReadU32(entry + 4), ReadU32(entry + 8)};
    if (path == PATHS.end() || u64{place.offset} + place.size > DISC_SIZE)
      continue;
    entries[path - PATHS.begin()] = {i, place};
    ++found;
  }
  return found == PATHS.size();
}

bool ReadIndex(const DiscIO::Volume& disc, const Place& place, Index& index)
{
  constexpr u32 BLOCK = 2048, MOST_FILES = 0x4000;
  std::array<u8, 8> head{};
  if (!disc.Read(place.offset, head.size(), head.data(), DiscIO::PARTITION_NONE) || ReadU32(head.data()) != 0x41465300)
    return false;
  // The archive's own numbers are little endian.
  const auto number = [](const u8* at) { return u32{at[0]} | at[1] << 8 | at[2] << 16 | u32{at[3]} << 24; };
  const u32 count = number(&head[4]);
  if (count == 0 || count > MOST_FILES)
    return false;
  std::vector<u8> files(count * 8);
  if (!disc.Read(place.offset + head.size(), files.size(), files.data(), DiscIO::PARTITION_NONE))
    return false;
  index.clear();
  const auto add = [&index](u32 blocks) {
    index.push_back(static_cast<u8>(blocks >> 8));
    index.push_back(static_cast<u8>(blocks));
  };
  add(number(files.data()) / BLOCK);
  for (u32 i = 0; i < count; ++i)
    add((number(&files[i * 8 + 4]) + BLOCK - 1) / BLOCK);
  return true;
}

// A bank starts with the places and sizes of its four parts. The sound data comes last.
bool ReadBank(const DiscIO::Volume& disc, const Place& place, Bank& bank)
{
  constexpr u32 HEADER = 0x40, MOST = 0x10000;
  const auto sounds = disc.ReadSwapped<u32>(u64{place.offset} + 0x1C, DiscIO::PARTITION_NONE);
  if (!sounds || *sounds < HEADER || *sounds > MOST || *sounds > place.size)
    return false;
  bank.offset = place.offset;
  bank.head.resize(*sounds);
  return disc.Read(place.offset, *sounds, bank.head.data(), DiscIO::PARTITION_NONE);
}

bool ReadBattle(const DiscIO::Volume& disc, const Entries& entries, Battle& battle)
{
  battle.banks.resize(PATHS.size() - CRIES);
  bool good = ReadIndex(disc, entries[LINES].place, battle.index);
  for (size_t i = CRIES; i < PATHS.size(); ++i)
    good = good && ReadBank(disc, entries[i].place, battle.banks[i - CRIES]);
  return good;
}

// The banks have the same sounds in the same order, but all numbers in the Japanese ones are one higher. They would
// clash with those of the other sounds, so everything but the places of the sounds comes from the USA bank.
bool Renumber(Bank& japanese, const Bank& usa)
{
  constexpr u32 PARTS = 0x20, SOUND = 32;
  auto& to = japanese.head;
  const auto& from = usa.head;
  if (to.size() != from.size() || !std::equal(to.begin(), to.begin() + PARTS, from.begin()))
    return false;
  const u32 sounds = ReadU32(&to[0x14]), size = ReadU32(&to[0x18]);
  if (sounds < 0x40 || u64{sounds} + size > to.size())
    return false;
  std::copy(from.begin() + 0x40, from.begin() + sounds, to.begin() + 0x40);
  for (u32 at = sounds; at + SOUND <= sounds + size; at += SOUND)
  {
    const u16 number = Common::swap16(&to[at]), wanted = Common::swap16(&from[at]);
    if (number == 0xFFFF || wanted == 0xFFFF)
      return number == wanted;
    std::copy_n(&from[at], 2, &to[at]);
  }
  return true;
}

// Opens the chosen disc when the setting has changed. True if the voices can be used.
bool OpenJapanese(Entries& entries, Index& index)
{
  static std::string s_path;
  static Entries s_entries{};
  static Index s_index;
  static bool s_usable = false;
  const std::string path =
      Config::Get(Config::SYMPHONIA_JAPANESE_SKITS) ? Config::Get(Config::SYMPHONIA_JAPANESE_DISC) : "";
  Battle usa;
  if (!path.empty() && path != s_path)
  {
    const std::lock_guard lock(s_mutex);
    if (!s_usa_found)
      return false;
    usa = s_usa_battle;
  }
  // A state that was made with the voices still reads from the disc after they are turned off.
  if (!path.empty() && path != s_path)
  {
    s_path = path;
    std::shared_ptr<DiscIO::Volume> disc = DiscIO::CreateDisc(path);
    s_usable = disc && disc->GetGameID() == "GTOJAF" && FindFiles(*disc, s_entries);
    if (!s_usable)
      ERROR_LOG_FMT(CORE, "The Japanese disc can't be used for the voices.");
    Battle battle;
    bool same = s_usable && ReadBattle(*disc, s_entries, battle) && battle.index.size() == usa.index.size() &&
                battle.banks.size() == usa.banks.size();
    for (size_t i = 0; same && i < battle.banks.size(); ++i)
      same = Renumber(battle.banks[i], usa.banks[i]);
    if (s_usable && !same)
      ERROR_LOG_FMT(CORE, "The Japanese disc can't be used for the voices in battles.");
    if (!same)
      battle = {};
    s_index = std::move(battle.index);
    const std::lock_guard lock(s_mutex);
    s_japanese = s_usable ? std::move(disc) : nullptr;
    s_japanese_banks = std::move(battle.banks);
  }
  entries = s_entries;
  index = s_index;
  return !path.empty() && s_usable;
}

// The game's memory. Null for an address outside of it.
u8* Ram(Core::System& system, u32 address, u32 size)
{
  auto& memory = system.GetMemory();
  if (address < 0x80000000 || address - 0x80000000 > memory.GetRamSizeReal() - size)
    return nullptr;
  return memory.GetRAM() + (address - 0x80000000);
}

// Points the game's file table at the wanted recordings.
void ChooseFiles(Core::System& system, bool skits, bool battles, const Entries& japanese_files)
{
  Entries usa;
  {
    const std::lock_guard lock(s_mutex);
    if (!s_usa_found)
      return;
    usa = s_usa;
  }
  const u8* const table_address = Ram(system, 0x80000038, 4);
  bool skits_changed = false;
  for (size_t i = 0; i < usa.size(); ++i)
  {
    // 4 bytes for the name, then the offset and the size
    u8* const entry = Ram(system, ReadU32(table_address) + usa[i].index * 12, 12);
    if (!entry)
      return;
    const Place now = {ReadU32(entry + 4), ReadU32(entry + 8)};
    const Place wanted = (i < LINES ? skits : battles) ? Place{static_cast<u32>(START + japanese_files[i].place.offset),
                                          japanese_files[i].place.size} :
                                    usa[i].place;
    // While the discs are changed, the table can still be the other disc's.
    if (now == wanted || (now != usa[i].place && !Owns(now.offset)))
      continue;
    WriteU32(entry + 4, wanted.offset);
    WriteU32(entry + 8, wanted.size);
    skits_changed |= i < LINES;
  }
  if (!skits_changed)
    return;
  // The numbers of the archives whose contents the game has looked up. It does that again now.
  for (const u32 address : {0x8035A1E8, 0x8035A1EC})
    WriteU32(Ram(system, address, 4), 0xFFFFFFFF);
}

// The game looks up the contents of the battle archive only once, when it starts.
void ChooseIndex(Core::System& system, bool battles, const Index& japanese)
{
  constexpr u32 ARCHIVE = 0x8034D430, COUNT = 8, NAME = 16, INDEX = 280;
  const std::string_view name = "BTL/BTLvoice.afs";
  Index usa;
  {
    const std::lock_guard lock(s_mutex);
    usa = s_usa_battle.index;
  }
  // Without the disc, a state that was made with the voices still has the other index.
  const Index& wanted = battles ? japanese : usa;
  if (wanted.empty())
    return;
  const u32 address = ReadU32(Ram(system, ARCHIVE, 4));
  u8* const archive = Ram(system, address, static_cast<u32>(INDEX + wanted.size()));
  // Not there yet while the game starts
  if (!archive || ReadU32(archive + COUNT) != wanted.size() / 2 - 1 ||
      !std::equal(name.begin(), name.end(), archive + NAME))
  {
    return;
  }
  if (!std::equal(wanted.begin(), wanted.end(), archive + INDEX))
    std::copy(wanted.begin(), wanted.end(), archive + INDEX);
}

// Every line of a skit is played with entry 0 of the game's volume table, which is silence.
void SetVolume(Core::System& system, bool japanese)
{
  constexpr u32 TABLE = 0x801F9BC4, MODE = 0x8035A762, SAVE = 0x8035A768;
  constexpr u32 VOICE_VOLUME = 404;
  constexpr u8 SILENT = 0x60;
  u8* const table = Ram(system, TABLE, 128);
  // Not there yet while the game starts
  if (table[1] != 0x5A || table[2] != 0x4C || table[127] != 0)
    return;
  u8 wanted = SILENT;
  if (japanese && Common::swap16(Ram(system, MODE, 2)) == 0x8B)
  {
    const u8* const save = Ram(system, ReadU32(Ram(system, SAVE, 4)), VOICE_VOLUME + 1);
    const u8 volume = save ? save[VOICE_VOLUME] & 0x7F : 0x7F;
    wanted = volume != 0 ? table[volume] : SILENT;
  }
  table[0] = wanted;
}
}  // namespace

void SetDisc(const DiscIO::Volume& disc)
{
  Entries entries{};
  Battle battle;
  const bool found = disc.GetGameID() == "GQSEAF" && FindFiles(disc, entries);
  if (found && !ReadBattle(disc, entries, battle))
    battle = {};
  const std::lock_guard lock(s_mutex);
  s_usa = entries;
  s_usa_found = found;
  s_usa_battle = std::move(battle);
}

void ApplyFrame(const Core::CPUThreadGuard& guard)
{
  Entries files{};
  Index index;
  const bool skits = OpenJapanese(files, index);
  const bool battles = skits && !index.empty() && Config::Get(Config::SYMPHONIA_JAPANESE_BATTLES);
  ChooseFiles(guard.GetSystem(), skits, battles, files);
  ChooseIndex(guard.GetSystem(), battles, index);
  SetVolume(guard.GetSystem(), skits);
}

bool Owns(u64 offset)
{
  return offset >= START && offset < START + DISC_SIZE && Symphonia::IsSymphonia();
}

bool Read(u64 offset, u32 length, u8* out)
{
  offset -= START;
  std::shared_ptr<DiscIO::Volume> disc;
  {
    const std::lock_guard lock(s_mutex);
    disc = s_japanese;
  }
  if (!disc || !disc->Read(offset, length, out, DiscIO::PARTITION_NONE))
  {
    std::fill_n(out, length, u8{0});
    return true;
  }
  const std::lock_guard lock(s_mutex);
  for (const Bank& bank : s_japanese_banks)
  {
    const u64 from = std::max<u64>(offset, bank.offset), to = std::min<u64>(offset + length, bank.offset + bank.head.size());
    if (from < to)
      std::copy(bank.head.begin() + (from - bank.offset), bank.head.begin() + (to - bank.offset), out + (from - offset));
  }
  return true;
}
}  // namespace SymphoniaVoices
