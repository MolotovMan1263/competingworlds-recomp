// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/Symphonia.h"

#include <algorithm>
#include <atomic>
#include <bit>
#include <chrono>
#include <cmath>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <thread>

#include <fmt/format.h>

#include "Common/CommonPaths.h"
#include "Common/Event.h"
#include "Common/FileUtil.h"
#include "Common/Swap.h"
#include "Core/Config/ConfigManager.h"
#include "Core/Config/MainSettings.h"
#include "Core/Config/StaticRecompSettings.h"
#include "Core/Core.h"
#include "Core/CoreTiming.h"
#include "Core/HW/DVD/DVDInterface.h"
#include "Core/HW/GPFifo.h"
#include "Core/HW/Memmap.h"
#include "Core/PowerPC/MMU.h"
#include "Core/PowerPC/PowerPC.h"
#include "Core/PowerPC/StaticRecomp/StaticRecompABI.h"
#include "Core/State.h"
#include "Core/SymphoniaArtes.h"
#include "Core/SymphoniaFiles.h"
#include "Core/SymphoniaLaterArtes.h"
#include "Core/System.h"
#include "VideoCommon/Present.h"

namespace Symphonia
{
namespace
{
using PowerPC::MMU;

struct Value
{
  u32 address;
  u32 normal;
  u32 wide;  // for 16:9
};

constexpr float WIDTH_4_3 = 640.0f, WIDTH_16_9 = 853.33331f, WIDTH_32_9 = 1706.6666f;
std::atomic<float> s_picture_width = WIDTH_16_9;

constexpr u32 W640 = 0x44200000, W853 = 0x44555555, R4_3 = 0x3FAAAAAB, R16_9 = 0x3FE38E39;

// From gamemasterplc's 16:9 Gecko code. The code changes that go with these are built into the
// recompiled module by recomp/hooks.py.
constexpr Value MAIN_VALUES[] = {
    {0x8035D88C, W640, W853},  {0x8035AE50, W640, W853}, {0x8035B728, W640, W853},
    {0x8035BB18, W640, W853},  {0x8035C44C, W640, W853}, {0x8035B654, R4_3, R16_9},
    {0x8035AFF8, R4_3, R16_9},
};
constexpr Value BATTLE_VALUES[] = {
    {0x812936C0, W640, W853}, {0x81296024, R4_3, R16_9}, {0x81296320, W640, W853},
    {0x81293D60, W640, W853}, {0x812939B8, W640, W853},
};
constexpr Value FIELD_VALUES[] = {{0x80C2D4E8, 0x3FB6DB6E, 0x3FF3CF38}};

template <size_t N>
void Apply(const Core::CPUThreadGuard& guard, const Value (&values)[N], float width)
{
  for (const Value& value : values)
  {
    const float normal = std::bit_cast<float>(value.normal);
    const u32 wanted = width == WIDTH_4_3  ? value.normal :
                       width == WIDTH_16_9 ? value.wide :
                                             std::bit_cast<u32>(normal * (width / WIDTH_4_3));
    const u32 now = MMU::HostRead<u32>(guard, value.address);
    // Only replace what this can have written, so nothing else that uses this memory is damaged.
    const float shown = std::bit_cast<float>(now);
    if (now != wanted && shown >= normal && shown <= normal * (WIDTH_32_9 / WIDTH_4_3) * 1.0001f)
      MMU::HostWrite<u32>(guard, wanted, value.address);
  }
}

float WantedWidth()
{
  if (!Config::Get(Config::SYMPHONIA_WIDESCREEN))
    return WIDTH_4_3;
  float shape = 16.0f / 9.0f;
  if (Config::Get(Config::SYMPHONIA_FIT_SCREEN) && g_presenter &&
      g_presenter->GetBackbufferHeight() > 0)
  {
    shape = static_cast<float>(g_presenter->GetBackbufferWidth()) /
            static_cast<float>(g_presenter->GetBackbufferHeight());
  }
  if (std::abs(shape - 16.0f / 9.0f) < 0.01f)
    return WIDTH_16_9;
  return std::clamp(shape * 480.0f, WIDTH_4_3, WIDTH_32_9);
}

// Read by the code that recomp/hooks.py builds into the recompiled module. This spot is
// after the last exception handler, which nothing uses.
constexpr u32 WORLD_60FPS_FLAG = 0x800017FC;
constexpr u32 WORLD_60FPS_ON = 0x36304650;
constexpr u32 CHEAT_FLAGS = 0x800017F8;
constexpr u32 SNOW_FLAG = 0x800017F4;
constexpr u32 SNOW_STARTED = 0x534E4F57;

constexpr u32 SAVE_POINTER = 0x8035A768;
constexpr u32 SAVE_SIZE = 8064;
constexpr u32 SAVE_LLOYD_EXP = 0x2D0;
constexpr u32 SAVE_ITEM_LIMIT = 7712;
constexpr u32 SAVE_BONUSES = 7740;
constexpr u32 SAVE_ORDER = 0xE9D;
constexpr u32 SAVE_BATTLES = 0x1E3E;
constexpr u32 SAVE_MEMBERS = 0x2B8;
constexpr u32 SAVE_MEMBER_SIZE = 0x118;
constexpr u32 GAME_MODE = 0x8035A762;
constexpr u16 MODE_BATTLE = 0x89;
constexpr u16 MODE_FIELD = 0x87;
constexpr u16 MODE_WORLD = 0x8A;
// Asking for a screen is done by writing its number without 0x80.
constexpr u16 MODE_BOOT = 0, ASK_INTRO = 5, MODE_INTRO = 0x85;
constexpr u32 MOVIE_CAN_SKIP =
    0x8035A718;  // the movie player ends the movie on Start if this is set
constexpr u32 SKIP_INTRO_LIMIT = 60 * 60;  // frames, in case something needs an answer
std::atomic<bool> s_press_start = false;
std::atomic<u16> s_mode = 0;
std::atomic<u32> s_disc = 0;
std::atomic<s64> s_card_written = 0;  // milliseconds, 0 for never
constexpr s64 CARD_REST = 3000;       // longer than the pauses while the game saves
// The battle module's fighters. The party comes first, in party order.
constexpr u32 FIGHTER_HP = 0x812DEF28;
constexpr u32 FIGHTER_SIZE = 0x1BA0;
constexpr u32 FIGHTER_STATS =
    0x812DDEC8;                      // pointer to: +0x20 max hp, +0x24 hp, +0x28 max tp, +0x2A tp
constexpr u32 AFFECTION = 0x5A;      // from the start of a member
constexpr u32 COOKING = 0xF4;        // 24 recipes, 8 is mastered
constexpr u32 SAVE_GRADE = 0x1F28;   // hundredths
constexpr u32 SAVE_BOTTLE = 0x1E23;  // 1 holy (fewer enemies), 2 dark (more)
constexpr u32 SAVE_UNISON = 0x1E50;
constexpr u32 AT_SAVE_POINT = 0x8035A73D;
constexpr u32 SAVE_VISITED = 7672;  // 16 bytes for each world
constexpr u32 PLACE = 0x802CB510;   // +0x1C world, +0x20 where to go next
// The overworld module's state: +4 x, +8 z, +0x86894 camera direction. As in its own corner map
// (0x80C0F848), x starts 3200 to the left and z runs the other way.
constexpr u32 WORLD_POINTER = 0x80C893A8;
constexpr s32 WORLD_WIDTH = 76800, WORLD_HEIGHT = 57600, WORLD_OFFSET = 3200;
constexpr u32 MAX_FIGHTERS = 12;
// The boxes shown after a battle: x, y, width and height as 16 bits each. They wait to the right of
// the picture and then come in by 32 a frame. The wide places are no whole number of steps away from
// the original ones, so that a box on its way in never looks like one that waits.
constexpr u32 BATTLE_POINTER = 0x812C0260;
constexpr u32 UNISON_GAUGE = 0x15916;  // in 1/16 of what the save keeps
constexpr s32 UNISON_FULL = 3200;
constexpr u32 ITEM_BOX = 412 + 156;
constexpr u32 ITEM_BOX_X = 656, ITEM_BOX_STEP = 8;
constexpr u32 OTHER_BOXES = 412 + 196;  // two of them, for cooking and EX Skills
constexpr u32 OTHER_BOX_X = 736, OTHER_BOX_STEP = 16;
constexpr u32 BOX_STEP = 412 + 195;
constexpr u8 BOX_STEP_WAIT = 0, BOX_STEP_CHANGE = 3;

std::mutex s_status_mutex;
Status s_status{};

std::optional<u32> FindSave(const Core::CPUThreadGuard& guard)
{
  if (!IsSymphonia() || !MMU::HostIsRAMAddress(guard, SAVE_POINTER))
    return std::nullopt;
  const u32 save = MMU::HostRead<u32>(guard, SAVE_POINTER);
  if (save < 0x80003100 || save > 0x81800000 - SAVE_SIZE || save % 4 != 0)
    return std::nullopt;
  // Zero on the title screen. A new game starts Lloyd at level 3, so he has some from the start.
  // (Play time is still zero in the opening scene.)
  if (MMU::HostRead<u32>(guard, save + SAVE_LLOYD_EXP) == 0)
    return std::nullopt;
  return save;
}

void WriteBonuses(const Core::CPUThreadGuard& guard, u32 save, u32 bonuses)
{
  // The other bits of this value aren't bonuses.
  const u16 other = MMU::HostRead<u16>(guard, save + SAVE_BONUSES) & ~BONUS_MASK;
  MMU::HostWrite<u16>(guard, static_cast<u16>(other | (bonuses & BONUS_MASK)), save + SAVE_BONUSES);
  const u8 limit = (bonuses & BONUS_30_ITEMS) != 0 ? 30 : 20;
  MMU::HostWrite<u8>(guard, limit, save + SAVE_ITEM_LIMIT);
}

void PutU16(Status& status, size_t at, u16 value)
{
  status[at] = static_cast<u8>(value >> 8);
  status[at + 1] = static_cast<u8>(value);
}

void PutU32(Status& status, size_t at, u32 value)
{
  PutU16(status, at, static_cast<u16>(value >> 16));
  PutU16(status, at + 2, static_cast<u16>(value));
}

void SaveWorldPosition(const Core::CPUThreadGuard& guard, Status& status)
{
  const u32 state = MMU::HostRead<u32>(guard, WORLD_POINTER);
  if (state < 0x80003100 || state > 0x81700000 || state % 4 != 0)
    return;
  const float x = std::bit_cast<float>(MMU::HostRead<u32>(guard, state + 4));
  const float z = std::bit_cast<float>(MMU::HostRead<u32>(guard, state + 8));
  // Both are zero while the overworld loads.
  if (!(std::abs(x) < 1000000.0f && std::abs(z) < 1000000.0f) || (x == 0.0f && z == 0.0f))
    return;
  const auto wrap = [](s32 value, s32 size) {
    return static_cast<u32>((value % size + size) % size);
  };
  status[2] = 1;
  PutU32(status, 276, wrap(static_cast<s32>(x) + WORLD_OFFSET, WORLD_WIDTH));
  PutU32(status, 280, wrap(WORLD_OFFSET - static_cast<s32>(z), WORLD_HEIGHT));
  PutU32(status, 284, MMU::HostRead<u32>(guard, state + 0x86894));
}

void SaveEnemies(const Core::CPUThreadGuard& guard, Status& status)
{
  u32 count = 0;
  for (u32 i = 0; i < MAX_FIGHTERS && count < MAX_ENEMIES; ++i)
  {
    const u32 stats = MMU::HostRead<u32>(guard, FIGHTER_STATS + i * FIGHTER_SIZE);
    if (stats < 0x80003100 || stats > 0x817FFF00 || stats % 4 != 0)
      continue;
    // Only enemies have a name here.
    const u8 first = MMU::HostRead<u8>(guard, stats + 4);
    const u32 max_hp = MMU::HostRead<u32>(guard, stats + 0x20);
    const s32 hp = MMU::HostRead<s32>(guard, stats + 0x24);
    if (first < 0x20 || first > 0x7E || max_hp == 0 || max_hp > 9999999)
      continue;
    const size_t to = 308 + count++ * 32;
    for (u32 letter = 0; letter < 20; ++letter)
      status[to + letter] = MMU::HostRead<u8>(guard, stats + 4 + letter);
    PutU16(status, to + 20, MMU::HostRead<u16>(guard, stats + 0x1C));
    PutU32(status, to + 24, std::min(static_cast<u32>(std::max(hp, 0)), max_hp));
    PutU32(status, to + 28, max_hp);
  }
  status[275] = static_cast<u8>(count);
}

void SaveStatus(const Core::CPUThreadGuard& guard, bool battle_loaded, bool world_loaded)
{
  Status status{};
  if (const std::optional<u32> save = FindSave(guard))
  {
    const auto copy = [&](size_t to, u32 from, u32 size) {
      for (u32 i = 0; i < size; ++i)
        status[to + i] = MMU::HostRead<u8>(guard, from + i);
    };
    status[0] = 1;
    status[1] = battle_loaded && MMU::HostRead<u16>(guard, GAME_MODE) == MODE_BATTLE;
    copy(4, *save, 4);
    copy(8, *save + 4, 8);
    copy(16, *save + SAVE_ORDER, 8);
    for (u32 i = 0; i < 9; ++i)
    {
      const size_t to = 24 + i * 24;
      const u32 member = *save + SAVE_MEMBERS + i * SAVE_MEMBER_SIZE;
      copy(to, member, 12);
      copy(to + 12, member + 0x10, 1);
      copy(to + 14, member + 0x12, 4);
      copy(to + 18, member + 0x36, 4);
      copy(to + 22, *save + SAVE_BATTLES + i * 2, 2);
    }
    for (u32 i = 0; i < 9; ++i)
      copy(256 + i * 2, *save + SAVE_MEMBERS + i * SAVE_MEMBER_SIZE + AFFECTION, 2);
    if (status[1] != 0)
    {
      for (u32 i = 0; i < 4; ++i)
        copy(240 + i * 4, FIGHTER_HP + i * FIGHTER_SIZE, 4);
      SaveEnemies(guard, status);
    }
    const u8 world = MMU::HostRead<u8>(guard, PLACE + 0x1C);
    if (world_loaded && world < 2 && MMU::HostRead<u16>(guard, GAME_MODE) == MODE_WORLD)
    {
      SaveWorldPosition(guard, status);
      status[274] = world;
      copy(288, *save + SAVE_VISITED + world * 16, 16);
      copy(304, PLACE + 0x20, 2);
    }
  }
  const std::lock_guard lock(s_status_mutex);
  s_status = status;
}

// Colette's and Genis's mystic artes normally take over from another arte when its chant starts.
// With this bit in their flags, the chant only ends that way, so on a button of their own it would
// never end. The save editor puts them into the list of learned artes.
constexpr u32 SAVE_LEARNED = 0x68;  // from the start of a member, one bit for each arte
struct MysticArte
{
  u32 member;
  u32 place;
  u32 flags;
  u32 normal;
};
constexpr u32 CHANTS_FOREVER = 0x20;
constexpr MysticArte MYSTIC_ARTES[] = {{1, 30, 0x8020860C, 0x010400A3},
                                       {2, 36, 0x80208504, 0x004401A3}};

// An arte of Raine's that the disc has complete, but not in her list of artes, where it would be the
// next one. The save editor can teach it. Without it, the list stays as it is on the disc.
constexpr u32 RAINE = 3, RAINES_ARTES = 0x80202DC8 + RAINE * 41;  // how many, then their numbers
constexpr u8 RAINES_ARTE_COUNT = 29, INSPECT_EYE = 225;

void AddInspectEye(const Core::CPUThreadGuard& guard, u32 save)
{
  const u64 learned =
      MMU::HostRead<u64>(guard, save + SAVE_MEMBERS + RAINE * SAVE_MEMBER_SIZE + SAVE_LEARNED);
  const bool wanted = (learned >> RAINES_ARTE_COUNT & 1) != 0;
  const u32 place = RAINES_ARTES + 1 + RAINES_ARTE_COUNT;
  const u8 count = MMU::HostRead<u8>(guard, RAINES_ARTES);
  const u8 arte = MMU::HostRead<u8>(guard, place);
  if (wanted && count == RAINES_ARTE_COUNT && arte == 0)
  {
    MMU::HostWrite<u8>(guard, INSPECT_EYE, place);
    MMU::HostWrite<u8>(guard, RAINES_ARTE_COUNT + 1, RAINES_ARTES);
  }
  else if (!wanted && count == RAINES_ARTE_COUNT + 1 && arte == INSPECT_EYE)
  {
    MMU::HostWrite<u8>(guard, RAINES_ARTE_COUNT, RAINES_ARTES);
    MMU::HostWrite<u8>(guard, 0, place);
  }
}

void FixMysticArtes(const Core::CPUThreadGuard& guard, u32 save)
{
  for (const MysticArte& arte : MYSTIC_ARTES)
  {
    const u64 learned = MMU::HostRead<u64>(
        guard, save + SAVE_MEMBERS + arte.member * SAVE_MEMBER_SIZE + SAVE_LEARNED);
    const u32 now = MMU::HostRead<u32>(guard, arte.flags);
    const u32 wanted =
        (learned >> arte.place & 1) != 0 ? arte.normal & ~CHANTS_FOREVER : arte.normal;
    // Only replace what is known, so nothing else that uses this memory can be damaged.
    if (now != wanted && (now | CHANTS_FOREVER) == arte.normal)
      MMU::HostWrite<u32>(guard, wanted, arte.flags);
  }
}

// The boxes wait just outside the original picture, where widescreen shows them. Let them wait
// further out. The game still stops them in the same place.
void MoveWaitingBoxes(const Core::CPUThreadGuard& guard, float shown)
{
  // The first place outside the picture with the given remainder, 872 and 880 for 16:9
  const auto outside = [shown](u32 remainder) {
    return static_cast<u16>((static_cast<u32>(shown) + 15 + 31 - remainder) / 32 * 32 + remainder);
  };
  const u32 battle = MMU::HostRead<u32>(guard, BATTLE_POINTER);
  if (battle < 0x81200000 || battle >= 0x81700000)
    return;
  const u8 step = MMU::HostRead<u8>(guard, battle + BOX_STEP);
  const u32 width = MMU::HostRead<u16>(guard, battle + ITEM_BOX + 4);
  if (step == BOX_STEP_WAIT && MMU::HostRead<u16>(guard, battle + ITEM_BOX) == ITEM_BOX_X &&
      (width == 260 || width == 520))
  {
    MMU::HostWrite<u16>(guard, outside(ITEM_BOX_STEP), battle + ITEM_BOX);
  }
  for (u32 box = battle + OTHER_BOXES; box < battle + OTHER_BOXES + 16; box += 8)
  {
    if (step != BOX_STEP_CHANGE && MMU::HostRead<u16>(guard, box) == OTHER_BOX_X &&
        MMU::HostRead<u32>(guard, box + 4) == ((520 << 16) | 36))
    {
      MMU::HostWrite<u16>(guard, outside(OTHER_BOX_STEP), box);
    }
  }
}

// The save's gauge is only read when a battle begins. This is the one that hits fill.
void FillUnison(const Core::CPUThreadGuard& guard, u32 cheats, bool in_battle)
{
  static s32 s_last = -1;
  static s32 s_rest = 0;
  const u32 battle = in_battle ? MMU::HostRead<u32>(guard, BATTLE_POINTER) : 0;
  if (battle < 0x81200000 || battle >= 0x81700000 ||
      (cheats & (CHEAT_UNISON | CHEAT_FAST_UNISON)) == 0)
  {
    s_last = -1;
    return;
  }
  const s32 before = static_cast<s16>(MMU::HostRead<u16>(guard, battle + UNISON_GAUGE));
  s32 now = before;
  if ((cheats & CHEAT_UNISON) != 0)
  {
    now = UNISON_FULL;
  }
  else if (const s32 gained = now - s_last; s_last >= 0 && gained > 0 && gained <= 320)
  {
    // 150 hits instead of 200, as in later versions. The last bit is left to a real hit, because
    // that is when the game tells the player that the gauge is full.
    s_rest += gained;
    now = std::max(now, std::min(now + s_rest / 3, UNISON_FULL - 1));
    s_rest %= 3;
  }
  if (now != before)
    MMU::HostWrite<u16>(guard, static_cast<u16>(now), battle + UNISON_GAUGE);
  s_last = now;
}

void ApplyCheats(const Core::CPUThreadGuard& guard, bool battle_loaded)
{
  const u32 cheats = static_cast<u32>(Config::Get(Config::SYMPHONIA_CHEATS)) & 0xFF;
  const u32 flags = cheats | (Config::Get(Config::SYMPHONIA_BLUR) ? 0 : FLAG_NO_BLUR);
  // The game's memory knows what was on before, also after going back to a quick save.
  const u32 before = MMU::HostRead<u32>(guard, CHEAT_FLAGS);
  if (before != flags)
    MMU::HostWrite<u32>(guard, flags, CHEAT_FLAGS);

  const std::optional<u32> save = FindSave(guard);
  if (!save)
    return;
  const u32 ended = before & 0xFF & ~cheats;
  const u16 mode = MMU::HostRead<u16>(guard, GAME_MODE);
  FixMysticArtes(guard, *save);
  AddInspectEye(guard, *save);

  if ((cheats & CHEAT_FEW_ENEMIES) != 0)
    MMU::HostWrite<u8>(guard, 1, *save + SAVE_BOTTLE);
  else if ((cheats & CHEAT_MANY_ENEMIES) != 0)
    MMU::HostWrite<u8>(guard, 2, *save + SAVE_BOTTLE);
  else if ((ended & (CHEAT_FEW_ENEMIES | CHEAT_MANY_ENEMIES)) != 0)
    MMU::HostWrite<u8>(guard, 0, *save + SAVE_BOTTLE);

  if ((cheats & CHEAT_UNISON) != 0)
    MMU::HostWrite<u8>(guard, 200, *save + SAVE_UNISON);
  FillUnison(guard, cheats, battle_loaded && mode == MODE_BATTLE);

  // The game uses other values while it saves, so only turn "no" into "yes".
  if (mode == MODE_FIELD || mode == MODE_WORLD)
  {
    if ((cheats & CHEAT_SAVE_ANYWHERE) != 0 && MMU::HostRead<u8>(guard, AT_SAVE_POINT) == 0)
      MMU::HostWrite<u8>(guard, 1, AT_SAVE_POINT);
    else if ((ended & CHEAT_SAVE_ANYWHERE) != 0 && MMU::HostRead<u8>(guard, AT_SAVE_POINT) == 1)
      MMU::HostWrite<u8>(guard, 0, AT_SAVE_POINT);
  }

  if (!battle_loaded || mode != MODE_BATTLE || (cheats & (CHEAT_HP | CHEAT_TP)) == 0)
    return;
  for (u32 i = 0; i < 4; ++i)
  {
    if (MMU::HostRead<u8>(guard, *save + SAVE_ORDER + i) == 0)
      break;
    const u32 stats = MMU::HostRead<u32>(guard, FIGHTER_STATS + i * FIGHTER_SIZE);
    if (stats < 0x80003100 || stats > 0x817FFF00 || stats % 4 != 0)
      continue;
    const s32 max_hp = MMU::HostRead<s32>(guard, stats + 0x20);
    const s32 hp = MMU::HostRead<s32>(guard, stats + 0x24);
    // Members who are down stay down, because standing up takes more than HP.
    if (hp <= 0 || max_hp <= 0 || max_hp > 9999)
      continue;
    if ((cheats & CHEAT_HP) != 0 && hp < max_hp)
      MMU::HostWrite<u32>(guard, static_cast<u32>(max_hp), stats + 0x24);
    const u16 max_tp = MMU::HostRead<u16>(guard, stats + 0x28);
    if ((cheats & CHEAT_TP) != 0 && max_tp <= 999)
      MMU::HostWrite<u16>(guard, max_tp, stats + 0x2A);
  }
}

// Runs the logos as fast as possible, then presses Start as soon as the intro movie begins. Asking
// for the title screen directly crashes the game, because the movie screen prepares it. Only once:
// the movie still plays when the title screen is left alone.
void SkipIntro(const Core::CPUThreadGuard& guard)
{
  enum class Step
  {
    Start,
    Logos,
    Movie,
    Done
  };
  static Step s_step = Step::Start;
  static u64 s_ticks = 0;
  static u32 s_frames = 0;
  const u64 ticks = guard.GetSystem().GetCoreTiming().GetTicks();
  if (ticks < s_ticks)
  {
    // Started again, or went back to a quick save.
    if (s_step == Step::Logos || s_step == Step::Movie)
      Config::SetCurrent(Config::MAIN_EMULATION_SPEED, 1.0f);
    s_press_start = false;
    s_step = Step::Start;
  }
  s_ticks = ticks;
  if (s_step == Step::Done)
    return;

  const u16 mode = MMU::HostRead<u16>(guard, GAME_MODE);
  if (s_step == Step::Start)
  {
    if (!Config::Get(Config::SYMPHONIA_SKIP_INTRO) || mode != MODE_BOOT)
    {
      s_step = Step::Done;
      return;
    }
    s_step = Step::Logos;
    s_frames = 0;
    Config::SetCurrent(Config::MAIN_EMULATION_SPEED, 0.0f);
  }
  ++s_frames;
  if (mode == MODE_INTRO)
    s_step = Step::Movie;

  const bool waiting =
      s_step == Step::Movie ? mode == MODE_INTRO : (mode == MODE_BOOT || mode == ASK_INTRO);
  if (waiting && s_frames < SKIP_INTRO_LIMIT)
  {
    // Press and let go, because the game looks for new presses.
    s_press_start = s_step == Step::Movie && s_frames % 8 < 4;
    return;
  }
  s_press_start = false;
  s_step = Step::Done;
  Config::SetCurrent(Config::MAIN_EMULATION_SPEED, 1.0f);
}
}  // namespace

bool IsSymphonia()
{
  return SConfig::GetInstance().GetGameID() == "GQSEAF";
}

bool HasStoryFlag(const Core::CPUThreadGuard& guard, u32 flag)
{
  constexpr u32 SAVE_FLAGS = 3229;
  const std::optional<u32> save = FindSave(guard);
  return save && (MMU::HostRead<u8>(guard, *save + SAVE_FLAGS + flag / 8) >> flag % 8 & 1) != 0;
}

float PictureWidth()
{
  return s_picture_width;
}

void ApplyFrame(const Core::CPUThreadGuard& guard)
{
  if (!IsSymphonia())
    return;
  s_mode = MMU::HostRead<u16>(guard, GAME_MODE);
  const float width = WantedWidth();
  s_picture_width = width;
  Apply(guard, MAIN_VALUES, width);
  const u32 world_60fps = Config::Get(Config::SYMPHONIA_WORLD_60FPS) ? WORLD_60FPS_ON : 0;
  if (MMU::HostRead<u32>(guard, WORLD_60FPS_FLAG) != world_60fps)
    MMU::HostWrite<u32>(guard, world_60fps, WORLD_60FPS_FLAG);
  // The modules share their memory with other things, so check that each one is loaded.
  const bool battle_loaded = MMU::HostRead<u32>(guard, 0x81201A44) == 0xC02436C0;
  if (battle_loaded)
  {
    Apply(guard, BATTLE_VALUES, width);
    if (width > WIDTH_4_3)
      MoveWaitingBoxes(guard, width);
  }
  const bool world_loaded = MMU::HostRead<u32>(guard, 0x80C2B274) == 0x4B4D23B1;
  if (world_loaded)
    Apply(guard, FIELD_VALUES, width);
  SkipIntro(guard);
  // The game sets this for the opening movie only. All movies are played by the same screen.
  if (MMU::HostRead<u16>(guard, GAME_MODE) == MODE_INTRO)
    MMU::HostWrite<u8>(guard, 1, MOVIE_CAN_SKIP);
  ApplyCheats(guard, battle_loaded);
  SymphoniaFiles::ApplyFrame(guard);
  const bool in_battle = battle_loaded && MMU::HostRead<u16>(guard, GAME_MODE) == MODE_BATTLE;
  SymphoniaArtes::ApplyFrame(guard, in_battle);
  SymphoniaLaterArtes::ApplyFrame(guard, in_battle);
  static u32 s_frame = 0;
  if (++s_frame % 8 != 0)
    return;
  SaveStatus(guard, battle_loaded, world_loaded);
  const int bonuses = Config::Get(Config::SYMPHONIA_BONUSES);
  if (bonuses >= 0)
  {
    if (const std::optional<u32> save = FindSave(guard))
      WriteBonuses(guard, *save, static_cast<u32>(bonuses));
  }
}

Status GetStatus()
{
  const std::lock_guard lock(s_status_mutex);
  return s_status;
}

static s64 Now()
{
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}

void SetDisc(u32 number)
{
  s_disc = number;
}

void NoteCardWrite()
{
  s_card_written = Now();
}

static bool CanQuickSaveOrLoad(Core::System& system)
{
  const s64 written = s_card_written;
  return IsSymphonia() && Core::IsRunning(system) && (written == 0 || Now() - written > CARD_REST);
}

static std::string QuickSavePath(const u32 disc)
{
  return fmt::format("{}quick-disc{}.sav", File::GetUserPath(D_STATESAVES_IDX), disc + 1);
}

// The disc that the newest quick save was made on
static u32 NewestQuickSave()
{
  return State::GetUnixTimeOfFile(QuickSavePath(1)) > State::GetUnixTimeOfFile(QuickSavePath(0));
}

// Starts saving or loading a state, and waits until that is over.
static QuickResult RunToEnd(Core::System& system, const std::function<void(State::DoneCallback)>& start)
{
  struct Outcome
  {
    Common::Event event;
    std::atomic<State::Result> result = State::Result::Failed;
  };
  // The game takes milliseconds to unpack a file, so try again until it's done with that.
  for (int tries = 0; tries < 100 && CanQuickSaveOrLoad(system); ++tries)
  {
    const auto outcome = std::make_shared<Outcome>();
    start([outcome](State::Result result) {
      outcome->result = result;
      outcome->event.Set();
    });
    while (!outcome->event.WaitFor(std::chrono::milliseconds(50)))
    {
      if (!Core::IsRunning(system))
        return QuickResult::Failed;
    }
    switch (outcome->result.load())
    {
    case State::Result::Done:
      return QuickResult::Done;
    case State::Result::Failed:
      return QuickResult::Failed;
    case State::Result::OtherDisc:
      return QuickResult::OtherDisc;
    case State::Result::NotNow:
      std::this_thread::sleep_for(std::chrono::milliseconds(10));
    }
  }
  return QuickResult::NotNow;
}

QuickResult QuickSave(Core::System& system)
{
  const u16 mode = s_mode;
  if (!CanQuickSaveOrLoad(system) ||
      (mode != MODE_FIELD && mode != MODE_WORLD && mode != MODE_BATTLE))
  {
    return QuickResult::NotNow;
  }
  File::CreateFullPath(File::GetUserPath(D_STATESAVES_IDX));
  return RunToEnd(system, [&system](State::DoneCallback done) {
    State::SaveAs(system, QuickSavePath(s_disc), std::move(done));
  });
}

QuickResult QuickLoad(Core::System& system)
{
  if (!CanQuickSaveOrLoad(system))
    return QuickResult::NotNow;
  const std::string path = QuickSavePath(NewestQuickSave());
  if (!File::Exists(path))
    return QuickResult::NothingSaved;
  return RunToEnd(system, [&system, &path](State::DoneCallback done) {
    State::LoadAs(system, path, std::move(done));
  });
}

u64 GetQuickSaveTime()
{
  return State::GetUnixTimeOfFile(QuickSavePath(NewestQuickSave()));
}

bool IsUnpacking(Core::System& system)
{
  if (!IsSymphonia())
    return false;
  // From where recomp/hooks.py starts the native unpacker, to the end of the loop that calls it
  constexpr auto inside = [](u32 address) { return address > 0x8015ABC4 && address < 0x8015ACCC; };
  const u8* const ram = system.GetMemory().GetRAM();
  const auto read = [ram](u32 address) -> u32 {
    if (address < 0x80000000 || address > 0x817FFFFC)
      return 0;
    return Common::swap32(ram + (address - 0x80000000));
  };
  // Whether one of the functions on this stack was called from there
  const auto calls = [&](u32 stack) {
    for (int depth = 0; depth < 64; ++depth)
    {
      const u32 next = read(stack);
      if (next <= stack)
        return false;
      if (inside(read(next + 4)))
        return true;
      stack = next;
    }
    return false;
  };

  const auto& ppc = system.GetPPCState();
  if (inside(ppc.pc) || inside(LR(ppc)) || calls(ppc.gpr[1]))
    return true;
  // An interrupt that hasn't put the registers away yet
  if (!ppc.msr.EE && inside(SRR0(ppc)))
    return true;
  // The game's other threads, and its current one during an interrupt. These are the SDK's OSThread and OSContext.
  constexpr u32 CONTEXT = 0x800000D4, FIRST_THREAD = 0x800000DC, THREAD = 0x800000E4;
  constexpr u32 STACK = 0x4, LINK = 0x84, PC = 0x198, NEXT = 0x2FC;
  u32 thread = read(FIRST_THREAD);
  for (int count = 0; thread != 0 && count < 64; ++count, thread = read(thread + NEXT))
  {
    if (thread == read(THREAD) && thread == read(CONTEXT))
      continue;
    if (inside(read(thread + PC)) || inside(read(thread + LINK)) || calls(read(thread + STACK)))
      return true;
  }
  return false;
}

bool MatchDisc(Core::System& system)
{
  if (!IsSymphonia())
    return true;
  auto& drive = system.GetDVDInterface();
  const u8 number = system.GetMemory().GetRAM()[6];
  // Without a disc, the state is either from the middle of a change, which goes on by itself, or it was loaded during
  // one. Loading cancelled that change then.
  const bool matches = drive.IsDiscInside() ? number == s_disc : drive.IsChangingDisc();
  return matches || drive.ReplaceDisc(number);
}

bool IsChangingDisc(Core::System& system)
{
  return IsSymphonia() && system.GetDVDInterface().IsChangingDisc();
}

bool IsPressingStart()
{
  return s_press_start;
}

bool Give(Core::System& system, Gift gift)
{
  if (!Core::IsRunning(system))
    return false;
  const Core::CPUThreadGuard guard(system);
  const std::optional<u32> save = FindSave(guard);
  if (!save)
    return false;
  switch (gift)
  {
  case Gift::Gald:
    MMU::HostWrite<u32>(guard, 99999999, *save);
    return true;
  case Gift::Grade:
    MMU::HostWrite<u32>(guard, 999999, *save + SAVE_GRADE);
    return true;
  case Gift::Cooking:
    for (u32 i = 0; i < 9; ++i)
    {
      for (u32 recipe = 0; recipe < 24; ++recipe)
        MMU::HostWrite<u8>(guard, 8,
                           *save + SAVE_MEMBERS + i * SAVE_MEMBER_SIZE + COOKING + recipe);
    }
    return true;
  }
  return false;
}

bool SetAffection(Core::System& system, u32 character, s32 value)
{
  if (character < 2 || character > 9 || !Core::IsRunning(system))
    return false;
  const Core::CPUThreadGuard guard(system);
  const std::optional<u32> save = FindSave(guard);
  if (!save)
    return false;
  MMU::HostWrite<u16>(guard, static_cast<u16>(std::clamp(value, 0, 9999)),
                      *save + SAVE_MEMBERS + (character - 1) * SAVE_MEMBER_SIZE + AFFECTION);
  return true;
}

s32 GetBonuses(Core::System& system)
{
  if (!Core::IsRunning(system))
    return -1;
  const Core::CPUThreadGuard guard(system);
  const std::optional<u32> save = FindSave(guard);
  if (!save)
    return -1;
  u32 bonuses = MMU::HostRead<u16>(guard, *save + SAVE_BONUSES) & BONUS_MASK;
  if (MMU::HostRead<u8>(guard, *save + SAVE_ITEM_LIMIT) == 30)
    bonuses |= BONUS_30_ITEMS;
  return static_cast<s32>(bonuses);
}

bool SetBonuses(Core::System& system, u32 bonuses)
{
  if (!Core::IsRunning(system))
    return false;
  const Core::CPUThreadGuard guard(system);
  const std::optional<u32> save = FindSave(guard);
  if (!save)
    return false;
  WriteBonuses(guard, *save, bonuses);
  return true;
}

namespace
{
u8* Ram(const CPUState& cpu, u32 address, u32 size)
{
  const u32 offset = address - 0x80000000u;
  return cpu.ram && cpu.ram_size >= size && offset <= cpu.ram_size - size ? cpu.ram + offset :
                                                                            nullptr;
}

float LoadFloat(const u8* at)
{
  return std::bit_cast<float>(Common::swap32(at));
}

using Matrix = std::array<float, 12>;

Matrix LoadMatrix(const u8* at)
{
  Matrix m;
  for (size_t i = 0; i < m.size(); ++i)
    m[i] = LoadFloat(at + i * 4);
  return m;
}

// The SDK's PSMTXConcat: r5 = r3 * r4.
bool MultiplyMatrices(CPUState& cpu)
{
  const u8* const a_at = Ram(cpu, cpu.gpr[3], 48);
  const u8* const b_at = Ram(cpu, cpu.gpr[4], 48);
  u8* const out = Ram(cpu, cpu.gpr[5], 48);
  if (!a_at || !b_at || !out)
    return false;

  const Matrix a = LoadMatrix(a_at), b = LoadMatrix(b_at);
  for (u32 row = 0; row < 3; ++row)
  {
    for (u32 column = 0; column < 4; ++column)
    {
      // Rounded after each step, as the console does.
      float v = a[row * 4] * b[column];
      v = static_cast<float>(double(a[row * 4 + 1]) * b[4 + column] + v);
      v = static_cast<float>(double(a[row * 4 + 2]) * b[8 + column] + v);
      if (column == 3)
        v += a[row * 4 + 3];
      const u32 bits = Common::swap32(std::bit_cast<u32>(v));
      std::memcpy(out + (row * 4 + column) * 4, &bits, sizeof(bits));
    }
  }
  cpu.downcount -= 51;
  cpu.pc = cpu.lr;
  return true;
}

void SendMatrixHeader(GPFifo::GPFifoManager& fifo, u32 slot)
{
  fifo.Write8(0x10);
  fifo.Write32(0x000B0000 | (slot * 4 & 0xFFFF));
}

// The SDK's GXLoadPosMtxImm.
bool LoadPositionMatrix(CPUState& cpu, GPFifo::GPFifoManager& fifo)
{
  const u8* const m = Ram(cpu, cpu.gpr[3], 48);
  if (!m)
    return false;
  SendMatrixHeader(fifo, cpu.gpr[4]);
  for (u32 i = 0; i < 12; ++i)
    fifo.Write32(Common::swap32(m + i * 4));
  cpu.downcount -= 40;
  cpu.pc = cpu.lr;
  return true;
}

// Falling snow. The game has 4096 flakes, and for each one it multiplies two matrices, loads the
// result and starts a new primitive with one square in it. Here the corners are worked out
// directly, so that the flakes can be sent together.
bool DrawSnow(CPUState& cpu, GPFifo::GPFifoManager& fifo)
{
  constexpr u32 FLAKES = 4096, FLAKE_SIZE = 10, FLAKES_AT_ONCE = 64;
  constexpr u32 VERTEX_FORMAT = 0x08700000;  // CP register 0x70: format 0, first part
  // Position and texture coordinate of the corners.
  constexpr s8 CORNERS[4][2] = {{-6, 6}, {6, 6}, {6, -6}, {-6, -6}};
  constexpr u8 COORDS[4][2] = {{0, 192}, {15, 192}, {15, 207}, {0, 207}};
  // Between two groups the game can be interrupted. It then comes back to the same place. This is
  // noted in the game's memory, so that a savestate made at that moment has it too.
  u8* const started_at = Ram(cpu, SNOW_FLAG, 4);
  if (!started_at)
    return false;
  const auto set_started = [started_at](bool started) {
    const u32 value = started ? Common::swap32(SNOW_STARTED) : 0;
    std::memcpy(started_at, &value, sizeof(value));
  };

  const u32 sda = cpu.gpr[13], sda2 = cpu.gpr[2], stack = cpu.gpr[1];
  u32 index = cpu.gpr[29];
  if (index == 0)
    set_started(false);
  else if (Common::swap32(started_at) != SNOW_STARTED)
    return false;

  const u8* const flakes_at = Ram(cpu, sda - 31416, 4);
  const u8* const gx_at = Ram(cpu, sda2 - 21176, 4);
  u8* const seed_at = Ram(cpu, sda - 31936, 4);
  const u8* const offsets_at = Ram(cpu, sda2 - 31684, 8);
  const u8* const center_at = Ram(cpu, cpu.gpr[31], 16);
  const u8* const view_at = Ram(cpu, cpu.gpr[27], 48);
  const u8* const facing_at = Ram(cpu, stack + 64, 48);
  if (!flakes_at || !gx_at || !seed_at || !offsets_at || !center_at || !view_at || !facing_at)
    return false;
  u8* const flakes = Ram(cpu, Common::swap32(flakes_at), FLAKES * FLAKE_SIZE);
  const u8* const format_at = Ram(cpu, Common::swap32(gx_at) + 28, 4);
  if (!flakes || !format_at)
    return false;
  const u32 format = Common::swap32(format_at);

  if (index == 0)
  {
    // The first flake is ready to be drawn the game's way, with only its corners missing.
    for (u32 i = 0; i < 4; ++i)
    {
      fifo.Write16(static_cast<u16>(CORNERS[i][0]));
      fifo.Write16(static_cast<u16>(CORNERS[i][1]));
      fifo.Write8(COORDS[i][0]);
      fifo.Write8(COORDS[i][1]);
    }
    // The others have three floats for the position, and a matrix that changes nothing.
    fifo.Write16(VERTEX_FORMAT >> 16);
    fifo.Write32((format & ~0x1FFu) | 1 | (4 << 1));
    SendMatrixHeader(fifo, 0);
    for (u32 i = 0; i < 12; ++i)
      fifo.Write32(i % 5 == 0 ? 0x3F800000 : 0);
    set_started(true);
    index = 1;
  }

  const Matrix view = LoadMatrix(view_at), facing = LoadMatrix(facing_at);
  std::array<std::array<float, 3>, 4> corners;
  for (u32 i = 0; i < 4; ++i)
  {
    std::array<float, 3> p;
    for (u32 row = 0; row < 3; ++row)
    {
      p[row] = facing[row * 4] * CORNERS[i][0] + facing[row * 4 + 1] * CORNERS[i][1] +
               facing[row * 4 + 3];
    }
    for (u32 row = 0; row < 3; ++row)
    {
      corners[i][row] = view[row * 4] * p[0] + view[row * 4 + 1] * p[1] + view[row * 4 + 2] * p[2] +
                        view[row * 4 + 3];
    }
  }

  u32 seed = Common::swap32(seed_at);
  const auto random = [&seed] {
    seed = seed * 1103515245 + 12345;
    return seed >> 16 & 0x7FFF;
  };
  const auto to_s16 = [](float v) { return static_cast<s16>(static_cast<s32>(v)); };
  const auto store = [](u8* at, s16 v) {
    at[0] = static_cast<u8>(static_cast<u16>(v) >> 8);
    at[1] = static_cast<u8>(v);
  };
  const auto load = [](const u8* at) { return static_cast<s16>(at[0] << 8 | at[1]); };
  const float half = LoadFloat(offsets_at), height = LoadFloat(offsets_at + 4);

  const u32 end = std::min(index + FLAKES_AT_ONCE, FLAKES);
  fifo.Write8(0x80);
  fifo.Write16(static_cast<u16>((end - index) * 4));
  for (; index < end; ++index)
  {
    u8* const flake = flakes + index * FLAKE_SIZE;
    if (flake[8] == 0)
    {
      // It has landed, so a new one starts above the middle of the view.
      store(flake, to_s16(LoadFloat(center_at + 4) + (random() & 0x7FF) - half));
      store(flake + 2, to_s16(LoadFloat(center_at + 8) + (random() & 0x7FF) - half));
      store(flake + 4, to_s16(height + LoadFloat(center_at + 12)));
      flake[8] = static_cast<u8>((random() & 15) + 3);
    }
    store(flake + 4, static_cast<s16>(load(flake + 4) - static_cast<s8>(flake[8])));
    if (load(flake + 4) < 0)
      flake[8] = 0;

    const float x = load(flake), y = load(flake + 2), z = load(flake + 4);
    std::array<float, 3> at;
    for (u32 row = 0; row < 3; ++row)
      at[row] = view[row * 4] * x + view[row * 4 + 1] * y + view[row * 4 + 2] * z;
    for (u32 i = 0; i < 4; ++i)
    {
      for (u32 row = 0; row < 3; ++row)
        fifo.Write32(std::bit_cast<u32>(at[row] + corners[i][row]));
      fifo.Write8(COORDS[i][0]);
      fifo.Write8(COORDS[i][1]);
    }
  }
  seed = Common::swap32(seed);
  std::memcpy(seed_at, &seed, sizeof(seed));

  cpu.gpr[29] = index;
  cpu.gpr[30] = index * FLAKE_SIZE;
  cpu.downcount -= FLAKES_AT_ONCE * 40;
  if (index == FLAKES)
  {
    fifo.Write16(VERTEX_FORMAT >> 16);
    fifo.Write32(format);
    set_started(false);
    cpu.pc = 0x8002B17C;
  }
  return true;
}
}  // namespace

bool RunNative(Core::System& system, CPUState& cpu)
{
  // None of these touch the guest's floating point registers, so they don't care whether the game
  // has floating point turned on. It is off for a moment after a thread switch, and the snow has to
  // be able to go on then: the recompiled code can't finish a group that was started here.
  const bool plain_floats = (cpu.gqr[0] & 0x00070007) == 0;
  switch (cpu.pc)
  {
  case PC_MATRIX_MULTIPLY:
    return plain_floats && MultiplyMatrices(cpu);
  case PC_LOAD_MATRIX:
    return plain_floats && LoadPositionMatrix(cpu, system.GetGPFifo());
  case PC_SNOW:
    return DrawSnow(cpu, system.GetGPFifo());
  default:
    return false;
  }
}
}  // namespace Symphonia
