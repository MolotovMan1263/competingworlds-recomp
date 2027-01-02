// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include <array>

#include "Common/CommonTypes.h"

namespace Core
{
class CPUThreadGuard;
class System;
}  // namespace Core
struct CPUState;

// Extras for the recompiled Tales of Symphonia (GQSEAF).
namespace Symphonia
{
// The Grade Shop's bonuses, as the game stores them in the save data.
enum Bonus : u32
{
  BONUS_TENSION = 0x04,
  BONUS_COMBO_EXP = 0x08,
  BONUS_HALF_EXP = 0x10,
  BONUS_DOUBLE_EXP = 0x20,
  BONUS_TEN_TIMES_EXP = 0x40,
  BONUS_GRADE = 0x80,
  BONUS_MASK = 0xFC,
  // Kept as an item limit rather than a bit.
  BONUS_30_ITEMS = 0x10000,
};

// Bits of the SymphoniaCheats setting. recomp/hooks.py uses the same values.
enum Cheat : u32
{
  CHEAT_HP = 0x01,
  CHEAT_TP = 0x02,
  CHEAT_FAST_UNISON = 0x04,
  CHEAT_FEW_ENEMIES = 0x10,
  CHEAT_MANY_ENEMIES = 0x20,
  CHEAT_SAVE_ANYWHERE = 0x40,
  CHEAT_UNISON = 0x80,
  // Not a cheat, but kept in the same word for the recompiled code.
  FLAG_NO_BLUR = 0x100,
};

// Changes that are made once and stay in the save data.
enum class Gift : u32
{
  Gald = 0,
  Grade = 1,
  Cooking = 2,
};
bool Give(Core::System& system, Gift gift);

enum class QuickResult : u32
{
  Done = 0,
  NothingSaved = 1,
  // Only while walking around, in scenes and in battle, and never while the game writes a real save.
  NotNow = 2,
  // The file couldn't be written or read. The quick save that was there before still is.
  Failed = 3,
  // The quick save was made on the other disc, and that one wasn't given.
  OtherDisc = 4,
};
// These return when the file is complete or the game is back in that moment. The UI has to call them on a thread of
// its own. Loading takes the newest quick save, and puts in the disc that belongs to it.
QuickResult QuickSave(Core::System& system);
QuickResult QuickLoad(Core::System& system);
// When the newest quick save was made, in milliseconds since 1970. 0 if there is none.
u64 GetQuickSaveTime();

// Whether the USA version of the game is running
bool IsSymphonia();
// Whether one of the story's markers is set in the game that is being played. Call it on the CPU thread.
bool HasStoryFlag(const Core::CPUThreadGuard& guard, u32 flag);

// For savestates, all on the CPU thread.
// True while the game unpacks a file. The native unpacker keeps its progress outside of the game's memory, so a state
// made now would go on with the wrong data.
bool IsUnpacking(Core::System& system);
// Puts in the disc that the game's memory says is in the drive. False if that one wasn't given.
bool MatchDisc(Core::System& system);
// True in the second between taking a disc out and putting the other one in
bool IsChangingDisc(Core::System& system);

// Called when a disc is inserted, and whenever the game writes to the memory card.
void SetDisc(u32 number);
void NoteCardWrite();

// True while the intro skip wants the first controller's Start button held.
bool IsPressingStart();

// character is 2 (Colette) to 9 (Kratos).
bool SetAffection(Core::System& system, u32 character, s32 value);

// Native versions of a few pieces of the game that are slow when they are recompiled one
// instruction at a time. Called before each jump into the recompiled code; true when the piece at
// cpu.pc was done here and cpu.pc has moved on.
constexpr u32 PC_MATRIX_MULTIPLY = 0x800FD6F0, PC_LOAD_MATRIX = 0x801172C4, PC_SNOW = 0x8002B114;
bool RunNative(Core::System& system, CPUState& cpu);

// How much of its own 640 units of width the game shows now: 640 for 4:3, 853.33 for 16:9.
float PictureWidth();

// Called once per frame on the CPU thread. Keeps the widescreen values in step with the setting.
void ApplyFrame(const Core::CPUThreadGuard& guard);

// What the lower screen of a dual-screen device shows. Big-endian, as the game stores it:
//   0  u8 1 when a game is in progress, u8 1 in battle, u8 1 on the overworld, unused
//   4  u32 gald, u16 encounters, u16 best combo, u32 play time in frames
//  16  u8[8] party order (character ids from 1, 0 for an empty place)
//  24  9 characters of 24 bytes: name[12], u8 level, unused, u16 hp, tp, max hp, max tp, battles
// 240  4 fighters: u16 hp, tp, in party order, only meaningful in battle
// 256  9 characters: s16 affection for Lloyd
// 274  u8 world (0 Sylvarant, 1 Tethe'alla), u8 number of enemies, only in battle
// 276  u32 x (up to 76800), u32 y (up to 57600), f32 camera direction in radians clockwise from
//      north, only on the overworld
// 288  u32[4] places visited in this world: bit n is place n + 1
// 304  u16 place to go to next (from 257 in Tethe'alla), 0 for none, 2 unused
// 308  8 enemies of 32 bytes: name[20], u16 level, 2 unused, u32 hp, u32 max hp
constexpr size_t MAX_ENEMIES = 8;
constexpr size_t STATUS_SIZE = 308 + MAX_ENEMIES * 32;
using Status = std::array<u8, STATUS_SIZE>;

// The latest status that ApplyFrame saved. Never stops the game.
Status GetStatus();

// The bonuses of the game being played, or -1 when no game has been started or loaded.
s32 GetBonuses(Core::System& system);
bool SetBonuses(Core::System& system, u32 bonuses);
}  // namespace Symphonia
