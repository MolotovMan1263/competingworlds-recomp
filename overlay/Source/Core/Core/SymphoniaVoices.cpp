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
// The lines in story scenes. The first eight are on disc 1, the others on disc 2.
constexpr std::array<const char*, 13> SCENES = {
    "ev/sce_001_009.afs", "ev/sce_011_020.afs", "ev/sce_021_030.afs", "ev/sce_031_040.afs", "ev/sce_041_050.afs",
    "ev/sce_051_060.afs", "ev/sce_061_070.afs", "ev/sce_071_083.afs", "ev/sce_084_090.afs", "ev/sce_091_100.afs",
    "ev/sce_101_110.afs", "ev/sce_111_120.afs", "ev/sce_121_132.afs"};
// The Japanese archives have another order, so the game gets archives that are put together here, each in a place of
// its own behind the Japanese disc.
constexpr u64 SCENES_START = 0xB8000000, SCENE_SIZE = 0x4000000;
constexpr u64 END = SCENES_START + SCENES.size() * SCENE_SIZE;
static_assert(START + DISC_SIZE <= SCENES_START && END <= 0x100000000);
constexpr u32 BLOCK = 2048;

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
using SceneEntries = std::array<Entry, SCENES.size()>;  // index 0 if the disc doesn't have it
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

struct File
{
  std::string name;
  Place place;  // the offset counts from the start of the archive
};
using Archive = std::vector<File>;

// An archive in the USA order. What is in neither the head nor a line is empty.
struct Scene
{
  struct Line
  {
    u32 at = 0;
    u32 size = 0;
    u64 from = 0;        // on the Japanese disc
    std::vector<u8> silence;  // instead of that
  };
  std::vector<u8> head;
  std::vector<Line> lines;
  u32 size = 0;
  std::shared_ptr<DiscIO::Volume> disc;
};
using Scenes = std::array<std::shared_ptr<const Scene>, SCENES.size()>;

// Written with the drive idle or from the CPU thread
std::mutex s_mutex;
Entries s_usa{};
bool s_usa_found = false;
Battle s_usa_battle;
std::shared_ptr<DiscIO::Volume> s_japanese;
std::vector<Bank> s_japanese_banks;
SceneEntries s_usa_scenes{};
std::array<Archive, SCENES.size()> s_usa_archives;
std::vector<u8> s_silence;  // a silent line of a skit
u32 s_usa_changes = 0;
Scenes s_scenes;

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
bool FindFiles(const DiscIO::Volume& disc, Entries& entries, SceneEntries& scenes)
{
  scenes = {};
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
    const auto scene = std::find(SCENES.begin(), SCENES.end(), folder + name);
    const Place place = {ReadU32(entry + 4), ReadU32(entry + 8)};
    if (u64{place.offset} + place.size > DISC_SIZE)
      continue;
    if (scene != SCENES.end())
      scenes[scene - SCENES.begin()] = {i, place};
    if (path == PATHS.end())
      continue;
    entries[path - PATHS.begin()] = {i, place};
    ++found;
  }
  return found == PATHS.size();
}

// The archives' own numbers are little endian.
u32 ReadLittle(const u8* at)
{
  return u32{at[0]} | at[1] << 8 | at[2] << 16 | u32{at[3]} << 24;
}

void WriteLittle(u8* at, u32 value)
{
  for (int i = 0; i < 4; ++i)
    at[i] = static_cast<u8>(value >> i * 8);
}

constexpr u32 Blocks(u32 size)
{
  return (size + BLOCK - 1) / BLOCK;
}

// The table at the start of an archive: a place for each file, then the one of the names
bool ReadArchive(const DiscIO::Volume& disc, const Place& place, Archive& files)
{
  constexpr u32 MOST_FILES = 0x4000, NAME = 48, NAME_LENGTH = 32;
  std::array<u8, 8> head{};
  if (!disc.Read(place.offset, head.size(), head.data(), DiscIO::PARTITION_NONE) || ReadU32(head.data()) != 0x41465300)
    return false;
  const u32 count = ReadLittle(&head[4]);
  if (count == 0 || count > MOST_FILES)
    return false;
  std::vector<u8> table((count + 1) * 8), names(count * NAME);
  if (!disc.Read(place.offset + head.size(), table.size(), table.data(), DiscIO::PARTITION_NONE))
    return false;
  const u32 names_at = ReadLittle(&table[count * 8]);
  if (names_at > place.size || names.size() > place.size - names_at ||
      !disc.Read(u64{place.offset} + names_at, names.size(), names.data(), DiscIO::PARTITION_NONE))
  {
    return false;
  }
  files.resize(count);
  for (u32 i = 0; i < count; ++i)
  {
    const u8* const name = &names[i * NAME];
    files[i] = {std::string(name, std::find(name, name + NAME_LENGTH, u8{0})),
                {ReadLittle(&table[i * 8]), ReadLittle(&table[i * 8 + 4])}};
    Common::ToLower(&files[i].name);
    if (files[i].place.offset > place.size || files[i].place.size > place.size - files[i].place.offset)
      return false;
  }
  return true;
}

bool ReadIndex(const DiscIO::Volume& disc, const Place& place, Index& index)
{
  Archive files;
  if (!ReadArchive(disc, place, files))
    return false;
  index.clear();
  const auto add = [&index](u32 blocks) {
    index.push_back(static_cast<u8>(blocks >> 8));
    index.push_back(static_cast<u8>(blocks));
  };
  add(files.front().place.offset / BLOCK);
  for (const File& file : files)
    add(Blocks(file.place.size));
  return true;
}

// Makes a silent line about as long as one of this size. The lines all have the same bit rate, and a silent one is the
// same frame over and over.
std::vector<u8> MakeSilence(const std::vector<u8>& sample, u32 size)
{
  constexpr u32 HEAD = 36, FRAME = 395, TAIL = 17, SAMPLES = 1152, COUNT = 12;
  if (sample.size() < HEAD + FRAME + TAIL)
    return {};
  const u32 frames = std::max<u32>(size / FRAME, 1);
  std::vector<u8> line(sample.begin(), sample.begin() + HEAD);
  WriteU32(&line[COUNT], frames * SAMPLES);
  for (u32 i = 0; i < frames; ++i)
    line.insert(line.end(), sample.begin() + HEAD, sample.begin() + HEAD + FRAME);
  line.insert(line.end(), sample.end() - TAIL, sample.end());
  return line;
}

// Puts the Japanese lines in the USA order. In a few places the USA version has two lines where the Japanese one says
// everything in the first, so the second is silent.
std::shared_ptr<const Scene> MakeScene(std::shared_ptr<DiscIO::Volume> disc, const Place& place, const Archive& usa,
                                       const std::vector<u8>& silence)
{
  Archive japanese;
  if (usa.empty() || !ReadArchive(*disc, place, japanese))
    return nullptr;
  auto scene = std::make_shared<Scene>();
  scene->head.resize(Blocks(static_cast<u32>(usa.size() + 2) * 8) * BLOCK);
  WriteU32(scene->head.data(), 0x41465300);
  WriteLittle(&scene->head[4], static_cast<u32>(usa.size()));
  u32 at = static_cast<u32>(scene->head.size());
  for (size_t i = 0; i < usa.size(); ++i)
  {
    Scene::Line line{.at = at};
    // One name is there twice, in the same order on both discs.
    const auto file = std::find_if(japanese.begin(), japanese.end(), [&](const File& x) { return x.name == usa[i].name; });
    if (file != japanese.end())
    {
      line.size = file->place.size;
      line.from = u64{place.offset} + file->place.offset;
      file->name.clear();
    }
    else
    {
      line.silence = MakeSilence(silence, usa[i].place.size);
      line.size = static_cast<u32>(line.silence.size());
    }
    if (line.size == 0)
      return nullptr;
    WriteLittle(&scene->head[8 + i * 8], line.at);
    WriteLittle(&scene->head[12 + i * 8], line.size);
    at += Blocks(line.size) * BLOCK;
    scene->lines.push_back(std::move(line));
  }
  if (at > SCENE_SIZE)
    return nullptr;
  scene->size = at;
  scene->disc = std::move(disc);
  return scene;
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
    SceneEntries scenes;
    s_usable = disc && disc->GetGameID() == "GTOJAF" && FindFiles(*disc, s_entries, scenes);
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

// Puts the archives of the USA disc in the drive together. Each Japanese disc has those of the same USA disc.
void OpenScenes()
{
  static std::array<std::string, 2> s_paths;
  static u32 s_changes = 0;
  const std::array<std::string, 2> paths = {Config::Get(Config::SYMPHONIA_JAPANESE_DISC),
                                            Config::Get(Config::SYMPHONIA_JAPANESE_DISC_2)};
  std::array<Archive, SCENES.size()> usa;
  std::vector<u8> silence;
  Scenes scenes;
  {
    const std::lock_guard lock(s_mutex);
    if (paths == s_paths && s_changes == s_usa_changes)
      return;
    s_changes = s_usa_changes;
    usa = s_usa_archives;
    silence = s_silence;
    // The game can still be reading from those of the other disc.
    if (paths == s_paths)
      scenes = s_scenes;
  }
  s_paths = paths;
  for (const std::string& path : paths)
  {
    std::shared_ptr<DiscIO::Volume> disc = path.empty() ? nullptr : DiscIO::CreateDisc(path);
    Entries entries;
    SceneEntries places;
    if (!disc || disc->GetGameID() != "GTOJAF" || !FindFiles(*disc, entries, places))
      continue;
    for (size_t i = 0; i < SCENES.size(); ++i)
    {
      if (scenes[i] || places[i].index == 0 || usa[i].empty())
        continue;
      scenes[i] = MakeScene(disc, places[i].place, usa[i], silence);
      if (!scenes[i])
        ERROR_LOG_FMT(CORE, "The Japanese disc can't be used for the voices in {}.", SCENES[i]);
    }
  }
  const std::lock_guard lock(s_mutex);
  s_scenes = std::move(scenes);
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
void ChooseFiles(Core::System& system, bool skits, bool battles, bool scenes, const Entries& japanese_files)
{
  Entries usa;
  SceneEntries usa_scenes;
  std::array<u32, SCENES.size()> scene_sizes{};
  {
    const std::lock_guard lock(s_mutex);
    if (!s_usa_found)
      return;
    usa = s_usa;
    usa_scenes = s_usa_scenes;
    for (size_t i = 0; scenes && i < SCENES.size(); ++i)
      scene_sizes[i] = s_scenes[i] ? s_scenes[i]->size : 0;
  }
  const u32 table = ReadU32(Ram(system, 0x80000038, 4));
  // True if the file has changed. While the discs are changed, the table can still be the other disc's.
  const auto choose = [&](const Entry& file, const Place& wanted) {
    // 4 bytes for the name, then the offset and the size
    u8* const entry = Ram(system, table + file.index * 12, 12);
    if (!entry)
      return false;
    const Place now = {ReadU32(entry + 4), ReadU32(entry + 8)};
    if (now == wanted || (now != file.place && !Owns(now.offset)))
      return false;
    WriteU32(entry + 4, wanted.offset);
    WriteU32(entry + 8, wanted.size);
    return true;
  };
  bool changed = false;
  for (size_t i = 0; i < usa.size(); ++i)
  {
    const Place& japanese = japanese_files[i].place;
    const bool wanted = i < LINES ? skits : battles;
    const bool done =
        choose(usa[i], wanted ? Place{static_cast<u32>(START + japanese.offset), japanese.size} : usa[i].place);
    changed |= done && i < LINES;
  }
  for (size_t i = 0; i < SCENES.size(); ++i)
  {
    const Place japanese = {static_cast<u32>(SCENES_START + i * SCENE_SIZE), scene_sizes[i]};
    if (usa_scenes[i].index != 0)
      changed |= choose(usa_scenes[i], japanese.size != 0 ? japanese : usa_scenes[i].place);
  }
  if (!changed)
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
bool ReadScene(u64 offset, u32 length, u8* out)
{
  std::fill_n(out, length, u8{0});
  std::shared_ptr<const Scene> scene;
  {
    const std::lock_guard lock(s_mutex);
    scene = s_scenes[offset / SCENE_SIZE];
  }
  if (!scene)
    return true;
  const u64 start = offset % SCENE_SIZE, end = start + length;
  if (start < scene->head.size())
    std::copy(scene->head.begin() + start, scene->head.begin() + std::min<u64>(end, scene->head.size()), out);
  // The last line that starts at or before this place
  auto line = std::upper_bound(scene->lines.begin(), scene->lines.end(), start,
                               [](u64 at, const Scene::Line& x) { return at < x.at; });
  if (line != scene->lines.begin())
    --line;
  for (; line != scene->lines.end() && line->at < end; ++line)
  {
    const u64 from = std::max<u64>(start, line->at), to = std::min<u64>(end, u64{line->at} + line->size);
    if (from >= to)
      continue;
    if (!line->silence.empty())
      std::copy(line->silence.begin() + (from - line->at), line->silence.begin() + (to - line->at), out + (from - start));
    else if (!scene->disc->Read(line->from + (from - line->at), to - from, out + (from - start), DiscIO::PARTITION_NONE))
      std::fill_n(out + (from - start), to - from, u8{0});
  }
  return true;
}
}  // namespace

void SetDisc(const DiscIO::Volume& disc)
{
  Entries entries{};
  SceneEntries scenes{};
  Battle battle;
  const bool found = disc.GetGameID() == "GQSEAF" && FindFiles(disc, entries, scenes);
  if (found && !ReadBattle(disc, entries, battle))
    battle = {};
  std::array<Archive, SCENES.size()> archives;
  std::vector<u8> silence;
  if (found)
  {
    for (size_t i = 0; i < SCENES.size(); ++i)
    {
      if (scenes[i].index != 0 && !ReadArchive(disc, scenes[i].place, archives[i]))
        archives[i].clear();
    }
    Archive skits;
    if (ReadArchive(disc, entries[LINES - 1].place, skits))
    {
      silence.resize(skits.front().place.size);
      if (!disc.Read(u64{entries[LINES - 1].place.offset} + skits.front().place.offset, silence.size(), silence.data(),
                     DiscIO::PARTITION_NONE))
      {
        silence.clear();
      }
    }
  }
  const std::lock_guard lock(s_mutex);
  s_usa_scenes = scenes;
  s_usa_archives = std::move(archives);
  s_silence = std::move(silence);
  ++s_usa_changes;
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
  const bool scenes = skits && Config::Get(Config::SYMPHONIA_JAPANESE_SCENES);
  if (scenes)
    OpenScenes();
  ChooseFiles(guard.GetSystem(), skits, battles, scenes, files);
  ChooseIndex(guard.GetSystem(), battles, index);
  SetVolume(guard.GetSystem(), skits);
}

bool Owns(u64 offset)
{
  return offset >= START && offset < END && Symphonia::IsSymphonia();
}

bool Read(u64 offset, u32 length, u8* out)
{
  if (offset >= SCENES_START)
    return ReadScene(offset - SCENES_START, length, out);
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
