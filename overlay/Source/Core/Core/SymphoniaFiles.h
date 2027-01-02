// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include <functional>
#include <string>

#include "Common/CommonTypes.h"

namespace Core
{
class CPUThreadGuard;
class System;
}  // namespace Core
namespace DiscIO
{
class Volume;
}

// Lets the game read files that aren't on the disc in the drive. The drive answers for places behind the end of the disc,
// and the game's own table of files, which it keeps in memory, points there.
namespace SymphoniaFiles
{
// Behind the end of every GameCube disc. The game keeps offsets in 32 bits.
constexpr u64 VOICES_START = 0x60000000, VOICES_END = 0xEC000000;
constexpr u64 EXTRAS_START = VOICES_END, EXTRAS_END = 0x100000000;

struct Place
{
  u32 offset = 0;
  u32 size = 0;
  bool operator==(const Place&) const = default;
};
struct Entry
{
  u32 index = 0;  // in the disc's file table. 0 is no file.
  Place place;
};

// Goes through the disc's file table, whose order is the same in the game's memory. Names are in small letters, such as
// "map/hra_t02.bin", and only those of files in a folder at the top are sure to be right. False if it can't be read.
bool ForEach(const DiscIO::Volume& disc, const std::function<void(const std::string& path, const Entry& entry)>& found);

// The game's memory. Null for an address outside of it.
u8* Ram(Core::System& system, u32 address, u32 size);

// Makes the game read a file from another place. True if that is a change. While the discs are changed, the table can
// still be the other disc's, so this waits until it has the file.
bool Redirect(Core::System& system, const Entry& file, const Place& wanted);

// Called when a disc goes into the drive, while the drive reads nothing.
void SetDisc(const DiscIO::Volume& disc);
// Called once per frame on the CPU thread.
void ApplyFrame(const Core::CPUThreadGuard& guard);
// Whether this part of the drive is behind the disc
bool Owns(u64 offset);
// Called on the drive's thread. What can't be read is zero, so that the game goes on.
void Read(u64 offset, u32 length, u8* out);
}  // namespace SymphoniaFiles
