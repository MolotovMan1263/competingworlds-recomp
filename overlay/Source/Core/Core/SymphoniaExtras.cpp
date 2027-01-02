// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaExtras.h"

#include <algorithm>
#include <array>
#include <initializer_list>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <vector>

#include "Common/Config/Config.h"
#include "Common/FileUtil.h"
#include "Common/Hash.h"
#include "Common/IOFile.h"
#include "Common/Logging/Log.h"
#include "Core/Config/StaticRecompSettings.h"
#include "Core/Core.h"
#include "Core/Symphonia.h"
#include "Core/SymphoniaFiles.h"
#include "Core/SymphoniaLaterArtes.h"
#include "DiscIO/Volume.h"

namespace SymphoniaExtras
{
namespace
{
using SymphoniaFiles::Entry;
using SymphoniaFiles::Place;

struct Room
{
  std::string path;
  u32 original_size = 0;  // of the file on the disc that it takes the place of
  Place place;            // in the file
};
struct Extras
{
  std::vector<Room> rooms;
  std::vector<u8> data;
};

// What the discs call someone, and the markers of the scenes in which they get the outfit of the PS2 version
struct Person
{
  std::string_view name;
  std::initializer_list<u32> scenes;
};
// In the order of the setting. Raine gets hers in the casino, whose scene isn't there.
constexpr u32 PEOPLE = 9, SETS = 2;
const std::array<Person, PEOPLE> s_people{{{"lloyd", {1312}},
                                           {"collet", {1313}},
                                           {"genius", {1314}},
                                           {"refill", {}},
                                           {"shihna", {1316, 1318}},
                                           {"zelosz", {1316}},
                                           {"presea", {1319}},
                                           {"regal", {1317}},
                                           {"kratos", {1312}}}};

// A file on the disc in the drive, and what can take its place: a room with more scenes, or someone's clothes
struct Choice
{
  Entry original;
  Place extra;
  u32 person = PEOPLE;  // none
  std::array<Place, SETS> outfits;
};

// Written with the drive idle
std::mutex s_mutex;
std::vector<Choice> s_files;
std::shared_ptr<const Extras> s_extras;

// The numbers in the file are little endian.
u32 ReadLittle(const u8* at)
{
  return u32{at[0]} | at[1] << 8 | at[2] << 16 | u32{at[3]} << 24;
}

// Whose clothes are in a file, such as lloyd000.bin, or btl/btllloyd003.cab for battles
u32 FindPerson(std::string_view name)
{
  constexpr std::string_view BATTLE = "btl/btl";
  if (name.starts_with(BATTLE))
    name.remove_prefix(BATTLE.size());
  const auto person = std::ranges::find_if(s_people, [&](const Person& one) { return name.starts_with(one.name); });
  return static_cast<u32>(person - s_people.begin());
}

// A head with the number of rooms, then for each its path, the size of the original, its place, size and CRC
std::shared_ptr<const Extras> Load(const std::string& path)
{
  constexpr std::string_view MAGIC = "CWEXTRA1";
  constexpr u32 HEAD = 12, PATH = 32, ROOM = PATH + 16;
  constexpr u64 MOST = SymphoniaFiles::EXTRAS_END - SymphoniaFiles::EXTRAS_START;
  File::IOFile file(path, "rb");
  auto extras = std::make_shared<Extras>();
  if (!file || file.GetSize() < HEAD || file.GetSize() > MOST)
    return nullptr;
  auto& data = extras->data;
  data.resize(file.GetSize());
  if (!file.ReadBytes(data.data(), data.size()) || !std::equal(MAGIC.begin(), MAGIC.end(), data.begin()))
    return nullptr;
  const u32 count = ReadLittle(&data[8]);
  if (count > (data.size() - HEAD) / ROOM)
    return nullptr;
  for (u32 i = 0; i < count; ++i)
  {
    const u8* const at = &data[HEAD + i * ROOM];
    const Place place = {ReadLittle(at + PATH + 4), ReadLittle(at + PATH + 8)};
    if (place.offset > data.size() || place.size > data.size() - place.offset ||
        Common::ComputeCRC32(&data[place.offset], place.size) != ReadLittle(at + PATH + 12))
    {
      return nullptr;
    }
    extras->rooms.push_back({std::string(at, std::find(at, at + PATH, u8{0})), ReadLittle(at + PATH), place});
  }
  return extras;
}
}  // namespace

void SetDisc(const DiscIO::Volume& disc)
{
  // Also with the setting off: a state that was made with it on can still be reading.
  const std::string path = File::GetUserPath(D_USER_IDX) + FILE_NAME;
  const std::shared_ptr<const Extras> extras = File::Exists(path) ? Load(path) : nullptr;
  if (!extras && (Config::Get(Config::SYMPHONIA_EXTRA_STORIES) || Config::Get(Config::SYMPHONIA_OUTFITS) != 0))
    ERROR_LOG_FMT(CORE, "The file with the extra story scenes and outfits is missing or can't be used.");
  std::vector<u8> artes;
  for (size_t i = 0; extras && i < extras->rooms.size(); ++i)
  {
    const Room& room = extras->rooms[i];
    if (room.path == SymphoniaLaterArtes::PATH && room.place.size != 0)
      artes.assign(&extras->data[room.place.offset], &extras->data[room.place.offset] + room.place.size);
  }
  SymphoniaLaterArtes::SetData(std::move(artes));
  std::vector<Choice> files;
  if (disc.GetGameID() == "GQSEAF")
  {
    SymphoniaFiles::ForEach(disc, [&](const std::string& name, const Entry& entry) {
      const auto find = [&](const std::string& path) {
        for (size_t i = 0; extras && i < extras->rooms.size(); ++i)
        {
          const Room& room = extras->rooms[i];
          if (room.path == path && room.original_size == entry.place.size)
            return Place{static_cast<u32>(SymphoniaFiles::EXTRAS_START + room.place.offset), room.place.size};
        }
        return entry.place;
      };
      const u32 person = FindPerson(name);
      if (!name.starts_with("map/") && person == PEOPLE)
        return;
      // The sets are in folders with their number.
      files.push_back({entry, find(name), person, {find("1/" + name), find("2/" + name)}});
    });
  }
  const std::lock_guard lock(s_mutex);
  s_files = std::move(files);
  s_extras = extras;
}

void ApplyFrame(const Core::CPUThreadGuard& guard)
{
  const bool scenes = Config::Get(Config::SYMPHONIA_EXTRA_STORIES);
  const u32 chosen = Config::Get(Config::SYMPHONIA_OUTFITS);
  std::array<Outfit, PEOPLE> outfits;
  for (u32 i = 0; i < PEOPLE; ++i)
  {
    outfits[i] = static_cast<Outfit>(chosen >> 2 * i & 3);
    if (outfits[i] == Outfit::FromScene)
    {
      const bool seen = std::ranges::any_of(s_people[i].scenes, [&](u32 flag) { return Symphonia::HasStoryFlag(guard, flag); });
      outfits[i] = seen ? Outfit::PS2 : Outfit::Normal;
    }
  }
  // All files, because a state can come from a time when other ones were changed.
  const std::lock_guard lock(s_mutex);
  for (const Choice& file : s_files)
  {
    Place wanted = scenes ? file.extra : file.original.place;
    if (file.person < PEOPLE)
    {
      const Outfit outfit = outfits[file.person];
      wanted = outfit == Outfit::Normal ? file.original.place : file.outfits[static_cast<u32>(outfit) - 1];
    }
    SymphoniaFiles::Redirect(guard.GetSystem(), file.original, wanted);
  }
}

void Read(u64 offset, u32 length, u8* out)
{
  std::fill_n(out, length, u8{0});
  std::shared_ptr<const Extras> extras;
  {
    const std::lock_guard lock(s_mutex);
    extras = s_extras;
  }
  if (extras && offset < extras->data.size())
    std::copy_n(&extras->data[offset], std::min<u64>(length, extras->data.size() - offset), out);
}
}  // namespace SymphoniaExtras
