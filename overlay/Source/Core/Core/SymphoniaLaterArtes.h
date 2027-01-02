// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include <vector>

#include "Common/CommonTypes.h"

namespace Core
{
class CPUThreadGuard;
}

// Three artes that only later versions of the game have complete. The GameCube discs have their names and their places
// in the characters' lists, but not what happens in battle, and the game would stop when someone used them. That part
// comes from the player's own Steam copy, see recomp/artes.py. Without it, they act like a similar arte.
namespace SymphoniaLaterArtes
{
// The path of their data in the extras file
constexpr const char* PATH = "artes";

// Empty if there is none. Can be called on any thread.
void SetData(std::vector<u8> data);

// Called once per frame on the CPU thread.
void ApplyFrame(const Core::CPUThreadGuard& guard, bool battle);
}  // namespace SymphoniaLaterArtes
