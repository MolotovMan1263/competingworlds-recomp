// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaVoices.h"

#include <algorithm>
#include <array>
#include <memory>
#include <mutex>
#include <string>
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
// Both Japanese discs have all three.
constexpr std::array<const char*, 3> PATHS = {"cv/cht_disc_1.afs", "cv/cht_disc_2.afs", "cv/cht_common.afs"};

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

// Written with the drive idle or from the CPU thread
std::mutex s_mutex;
Entries s_usa{};
bool s_usa_found = false;
std::shared_ptr<DiscIO::Volume> s_japanese;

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

// Opens the chosen disc when the setting has changed. True if the voices can be used.
bool OpenJapanese(Entries& entries)
{
  static std::string s_path;
  static Entries s_entries{};
  static bool s_usable = false;
  const std::string path =
      Config::Get(Config::SYMPHONIA_JAPANESE_SKITS) ? Config::Get(Config::SYMPHONIA_JAPANESE_DISC) : "";
  // A state that was made with the voices still reads from the disc after they are turned off.
  if (!path.empty() && path != s_path)
  {
    s_path = path;
    std::shared_ptr<DiscIO::Volume> disc = DiscIO::CreateDisc(path);
    s_usable = disc && disc->GetGameID() == "GTOJAF" && FindFiles(*disc, s_entries);
    if (!s_usable)
      ERROR_LOG_FMT(CORE, "The Japanese disc can't be used for the voices.");
    const std::lock_guard lock(s_mutex);
    s_japanese = s_usable ? std::move(disc) : nullptr;
  }
  entries = s_entries;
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
void ChooseFiles(Core::System& system, bool japanese, const Entries& japanese_files)
{
  Entries usa;
  {
    const std::lock_guard lock(s_mutex);
    if (!s_usa_found)
      return;
    usa = s_usa;
  }
  const u8* const table_address = Ram(system, 0x80000038, 4);
  bool changed = false;
  for (size_t i = 0; i < usa.size(); ++i)
  {
    // 4 bytes for the name, then the offset and the size
    u8* const entry = Ram(system, ReadU32(table_address) + usa[i].index * 12, 12);
    if (!entry)
      return;
    const Place now = {ReadU32(entry + 4), ReadU32(entry + 8)};
    const Place wanted = japanese ? Place{static_cast<u32>(START + japanese_files[i].place.offset),
                                          japanese_files[i].place.size} :
                                    usa[i].place;
    // While the discs are changed, the table can still be the other disc's.
    if (now == wanted || (now != usa[i].place && !Owns(now.offset)))
      continue;
    WriteU32(entry + 4, wanted.offset);
    WriteU32(entry + 8, wanted.size);
    changed = true;
  }
  if (!changed)
    return;
  // The numbers of the archives whose contents the game has looked up. It does that again now.
  for (const u32 address : {0x8035A1E8, 0x8035A1EC})
    WriteU32(Ram(system, address, 4), 0xFFFFFFFF);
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
  const bool found = disc.GetGameID() == "GQSEAF" && FindFiles(disc, entries);
  const std::lock_guard lock(s_mutex);
  s_usa = entries;
  s_usa_found = found;
}

void ApplyFrame(const Core::CPUThreadGuard& guard)
{
  Entries files{};
  const bool japanese = OpenJapanese(files);
  ChooseFiles(guard.GetSystem(), japanese, files);
  SetVolume(guard.GetSystem(), japanese);
}

bool Owns(u64 offset)
{
  return offset >= START && offset < START + DISC_SIZE && Symphonia::IsSymphonia();
}

bool Read(u64 offset, u32 length, u8* out)
{
  std::shared_ptr<DiscIO::Volume> disc;
  {
    const std::lock_guard lock(s_mutex);
    disc = s_japanese;
  }
  if (!disc || !disc->Read(offset - START, length, out, DiscIO::PARTITION_NONE))
    std::fill_n(out, length, u8{0});
  return true;
}
}  // namespace SymphoniaVoices
