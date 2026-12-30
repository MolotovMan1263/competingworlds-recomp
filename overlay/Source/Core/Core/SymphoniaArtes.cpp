// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaArtes.h"

#include <algorithm>
#include <array>
#include <atomic>

#include "Core/Core.h"
#include "Core/PowerPC/MMU.h"
#include "Core/Symphonia.h"
#include "Core/System.h"
#include "InputCommon/GCPadStatus.h"

namespace SymphoniaArtes
{
namespace
{
using PowerPC::MMU;

constexpr u32 SAVE_POINTER = 0x8035A768;
constexpr u32 MEMBERS = 9, FIRST_MEMBER = 0x2B8, MEMBER_SIZE = 0x118;
constexpr u32 LEARNED = 0x68;  // from the start of a member: one bit for each arte in the character's list
constexpr u32 SLOTS = 0xD8;    // from the start of a member: the artes for neutral, up, down and to the side
constexpr u32 SET_SIZE = 4;

// Never used by the game, but saved and cleared together with the rest: a mark, one bit for each member who has the two
// sets swapped right now, and the sets.
constexpr u32 SECOND = 0x1D00, SWAPPED = SECOND + 4, SECOND_SETS = SECOND + 8;
constexpr u32 MARK = 0x41525432;

constexpr u32 LISTS = 0x80202DC8, LIST_SIZE = 41;  // for each character: how many artes, and their numbers
constexpr u32 TECH_PAGE = 0x802CE0E0;  // u16: 0 and 1 while the menu is closed or asks for the character

constexpr u32 PLAYERS = 4;
constexpr u32 FIGHTERS = 0x812DDEC0, FIGHTER_SIZE = 0x1BA0;  // starts with a pointer to the member
constexpr u32 FIGHTER_PORT = 4221;                           // u8: the controller is in the upper two bits

// The game may look at the slots a few frames after the button, so letting go of both at once has to work.
constexpr u32 LINGER = 10;

struct Player
{
  u16 buttons = 0;
  u32 linger = 0;
};
std::array<Player, PLAYERS> s_players;
std::atomic<bool> s_battle = false, s_tech_page = false, s_any_set = false;

bool HasLearned(const Core::CPUThreadGuard& guard, const u32 member, const u32 who, const u16 arte)
{
  const u32 list = LISTS + who * LIST_SIZE;
  const u64 learned = MMU::HostRead<u64>(guard, member + LEARNED);
  const u32 count = std::min<u32>(MMU::HostRead<u8>(guard, list), LIST_SIZE - 1);
  for (u32 i = 0; i < count; ++i)
  {
    if (MMU::HostRead<u8>(guard, list + 1 + i) == arte)
      return (learned >> i & 1) != 0;
  }
  return false;
}

void Swap(const Core::CPUThreadGuard& guard, const u32 save, const u32 who)
{
  const u32 member = save + FIRST_MEMBER + who * MEMBER_SIZE;
  for (u32 i = 0; i < SET_SIZE; ++i)
  {
    const u32 slot = member + SLOTS + i * 2, other = save + SECOND_SETS + (who * SET_SIZE + i) * 2;
    const u16 now = MMU::HostRead<u16>(guard, slot);
    // An arte can be forgotten while it is only in the hidden set.
    const u16 next = MMU::HostRead<u16>(guard, other);
    MMU::HostWrite<u16>(guard, next != 0 && HasLearned(guard, member, who, next) ? next : 0, slot);
    MMU::HostWrite<u16>(guard, now, other);
  }
}

// Whether the member's hidden set has an arte
bool HasHidden(const Core::CPUThreadGuard& guard, const u32 save, const u32 who)
{
  return MMU::HostRead<u64>(guard, save + SECOND_SETS + who * SET_SIZE * 2) != 0;
}

// Which members should have their second set in place, one bit each. In battle, those without one keep their artes.
u32 Wanted(const Core::CPUThreadGuard& guard, const u32 save, const u32 swapped)
{
  if (!s_battle)
    return s_tech_page && s_players[0].linger != 0 ? (1 << MEMBERS) - 1 : 0;
  u32 wanted = 0;
  for (u32 i = 0; i < PLAYERS; ++i)
  {
    const u32 fighter = FIGHTERS + i * FIGHTER_SIZE;
    const u32 offset = MMU::HostRead<u32>(guard, fighter) - save - FIRST_MEMBER;
    if (offset >= MEMBERS * MEMBER_SIZE || offset % MEMBER_SIZE != 0)
      continue;
    const u32 who = offset / MEMBER_SIZE;
    if (s_players[MMU::HostRead<u8>(guard, fighter + FIGHTER_PORT) >> 6].linger != 0 &&
        ((swapped >> who & 1) != 0 || HasHidden(guard, save, who)))
    {
      wanted |= 1 << who;
    }
  }
  return wanted;
}

// The mark is only written where nothing else is.
bool Prepare(const Core::CPUThreadGuard& guard, const u32 save)
{
  for (u32 at = SECOND; at < SECOND_SETS + MEMBERS * SET_SIZE * 2; at += 4)
  {
    if (MMU::HostRead<u32>(guard, save + at) != 0)
      return false;
  }
  MMU::HostWrite<u32>(guard, MARK, save + SECOND);
  return true;
}
}  // namespace

void TakePad(Core::System& system, const int port, GCPadStatus& pad)
{
  const bool held = (pad.button & PAD_SECOND_ARTES) != 0;
  pad.button &= ~PAD_SECOND_ARTES;
  if (port < 0 || port >= static_cast<int>(PLAYERS) || !Symphonia::IsSymphonia())
    return;

  Player& player = s_players[port];
  const bool pressed = (pad.button & ~player.buttons) != 0;
  player.buttons = pad.button;
  if (held)
    player.linger = LINGER;
  else if (pressed)
    player.linger = 0;  // This press is meant for the normal set.
  else if (player.linger != 0)
    --player.linger;

  const Core::CPUThreadGuard guard(system);
  if (!MMU::HostIsRAMAddress(guard, SAVE_POINTER))
    return;
  const u32 save = MMU::HostRead<u32>(guard, SAVE_POINTER);
  if (!MMU::HostIsRAMAddress(guard, save))
    return;
  // What is swapped is kept in the game's memory, so that loading a state from the middle of it works too.
  const bool marked = MMU::HostRead<u32>(guard, save + SECOND) == MARK;
  const u32 swapped = marked ? MMU::HostRead<u32>(guard, save + SWAPPED) : 0;
  const u32 wanted = Wanted(guard, save, swapped);
  if (swapped == wanted || (!marked && !Prepare(guard, save)))
    return;
  for (u32 who = 0; who < MEMBERS; ++who)
  {
    if (((swapped ^ wanted) >> who & 1) != 0)
      Swap(guard, save, who);
  }
  MMU::HostWrite<u32>(guard, wanted, save + SWAPPED);
}

void ApplyFrame(const Core::CPUThreadGuard& guard, const bool battle)
{
  s_battle = battle;
  s_tech_page = !battle && MMU::HostRead<u16>(guard, TECH_PAGE) > 1;

  bool any = false;
  const u32 save = battle ? MMU::HostRead<u32>(guard, SAVE_POINTER) : 0;
  if (MMU::HostIsRAMAddress(guard, save) && MMU::HostRead<u32>(guard, save + SECOND) == MARK)
  {
    any = MMU::HostRead<u32>(guard, save + SWAPPED) != 0;
    for (u32 who = 0; who < MEMBERS && !any; ++who)
      any = HasHidden(guard, save, who);
  }
  s_any_set = any;
}

bool UsesButton()
{
  return s_tech_page || (s_battle && s_any_set);
}
}  // namespace SymphoniaArtes
