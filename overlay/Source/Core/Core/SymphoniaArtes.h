// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include "Common/CommonTypes.h"

namespace Core
{
class CPUThreadGuard;
class System;
}  // namespace Core
struct GCPadStatus;

// A second set of four artes for every character. One more button, which the GameCube pad doesn't have, shows it to the
// game for as long as it is held: in battle, and in the game's own Tech menu, where the player fills it.
// The sets are kept in an unused part of the save data, so the game saves and loads them.
namespace SymphoniaArtes
{
// Called on the CPU thread whenever the game reads a controller. Takes the extra button out again.
void TakePad(Core::System& system, int port, GCPadStatus& pad);

// Called once per frame on the CPU thread.
void ApplyFrame(const Core::CPUThreadGuard& guard, bool battle);

// Whether the button does something right now. Can be called on any thread.
bool UsesButton();
}  // namespace SymphoniaArtes
