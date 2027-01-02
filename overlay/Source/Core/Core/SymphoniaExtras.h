// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include "Common/CommonTypes.h"

namespace Core
{
class CPUThreadGuard;
}
namespace DiscIO
{
class Volume;
}

// Story scenes and outfits that only later versions of the game have. The PC launcher makes a file with the changed rooms
// and the clothes from the player's own Steam copy and disc, see recomp/extras.py and recomp/outfits.py. The settings say
// which of them the game reads from there.
namespace SymphoniaExtras
{
// The file, in the user folder
constexpr const char* FILE_NAME = "ExtraStories.dat";

// What someone wears in place of the normal clothes. The costumes that the game itself has stay as they are.
enum class Outfit : u32
{
  Normal = 0,
  PS2 = 1,
  Tales = 2,
  // That of the PS2 version, but only once its scene was seen
  FromScene = 3,
};

void SetDisc(const DiscIO::Volume& disc);
void ApplyFrame(const Core::CPUThreadGuard& guard);
// The offset counts from SymphoniaFiles::EXTRAS_START and is the one in the file.
void Read(u64 offset, u32 length, u8* out);
}  // namespace SymphoniaExtras
