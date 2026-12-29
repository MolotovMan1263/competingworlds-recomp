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

// The Japanese voices, for skits, battles and story scenes. The USA version plays a silent recording for every line of a skit and also mutes
// them. This makes the game read those files from the player's own Japanese disc instead, and lifts the mute.
// Nothing is copied: the drive answers for a second disc that starts where the first one ends.
namespace SymphoniaVoices
{
// Called when a disc goes into the drive, while the drive reads nothing.
void SetDisc(const DiscIO::Volume& disc);

// Called once per frame on the CPU thread.
void ApplyFrame(const Core::CPUThreadGuard& guard);

// Whether this part of the drive belongs to the Japanese disc
bool Owns(u64 offset);
// Called on the drive's thread. Without the disc, for example after loading a state that was made with it, this gives
// silence, so that the game goes on.
bool Read(u64 offset, u32 length, u8* out);
}  // namespace SymphoniaVoices
