// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaLaterArtes.h"

#include <algorithm>
#include <array>
#include <mutex>
#include <optional>
#include <string_view>
#include <utility>

#include "Common/Logging/Log.h"
#include "Common/Swap.h"
#include "Core/Config/CheatSettings.h"
#include "Core/Core.h"
#include "Core/HW/Memmap.h"
#include "Core/PowerPC/MMU.h"
#include "Core/System.h"

namespace SymphoniaLaterArtes
{
namespace
{
using PowerPC::MMU;

struct Arte
{
  u32 number;       // in the game's table of artes
  u32 action;       // what a fighter does, the number of the record and the function
  u32 similar;      // the action to use without the file
  u32 kind, usual_kind;
  u32 value, usual_value;
  u32 power;        // 0 on the discs
  std::string_view text;
};
// The numbers are those of later versions.
constexpr std::array<Arte, 3> ARTES{{
    {30, 0x1E, 0x15, 0x00040110, 0x120, 0x96, 0x96, 0x004B0064, "Lv. 3 Sp. Attack: a flurry of cuts, \nthen a blow with both swords."},
    {196, 0x84, 0x7D, 0x00040110, 0x110, 0x32, 0x96, 0x0032005A, "Special Attack: hit enemies all around \nwith a burst of battle energy."},
    {198, 0x86, 0x85, 0x04040100, 0x110, 0x32, 0x96, 0x0032005A, "Anti-air attack: rising kicks that end \nin a pillar of light."},
}};
constexpr std::string_view NO_FILE = "Needs the file with the Steam extras.\nActs like a similar attack without it.";

constexpr u32 TABLE = 0x80202F90, TABLE_ENTRY = 0x58;
constexpr u32 TABLE_TEXT = 0x0C, TABLE_KIND = 0x34, TABLE_VALUE = 0x38, TABLE_POWER = 0x4C;
constexpr u32 NO_TEXT = 0x8035BF18;  // what the discs have there

constexpr u32 BATTLE_POINTER = 0x812C0260;
constexpr u32 RECORDS = 0x15FB4, RECORD_SIZE = 112, VARIANTS = 4, VARIANT_SIZE = 28;
constexpr u32 EFFECTS = 0x7A610;           // the file's third part
constexpr u32 FUNCTIONS = 0x8129DFA0;      // one pointer for each action
constexpr u32 BATTLE_FILE = 0x802CB5FC;    // BTLusual.dat, which stays in memory all the time
constexpr u32 BATTLE_FILE_SIZE = 0xE5520;

// Neither the game nor the console's system uses this memory. Gecko codes would.
constexpr u32 OWN_START = 0x80001900, OWN_END = 0x80003000, TEXT_SIZE = 96;
constexpr u32 OWN_RECORDS = OWN_START + static_cast<u32>(ARTES.size()) * TEXT_SIZE;

struct Data
{
  u32 record = 0;  // the address in the game's memory, or 0
  std::vector<u8> head;
  u32 effect = 0;
  std::vector<u8> steps;
};
struct Ready
{
  std::vector<u8> own;  // the memory from OWN_START
  std::array<Data, ARTES.size()> artes;
};

std::mutex s_mutex;
std::optional<Ready> s_ready;

bool IsIn(const u32 address, const u32 start, const u32 size)
{
  return address >= start && address - start < size;
}

// The size that each of a record's four kinds of parts has
constexpr std::array<u32, 4> PART_SIZES = {28, 32, 12, 2};

// Turns a record into what the game makes of it when a battle begins: for each variant five numbers and four pointers.
std::vector<u8> MakeHead(const u8* record, const u32 size, const u32 address)
{
  constexpr u32 NUMBERS = 12;
  std::vector<u8> head;
  if (size < 16 + RECORD_SIZE + 16)
    return head;
  for (u32 i = 0; i < VARIANTS; ++i)
  {
    const u8* const variant = record + 16 + i * VARIANT_SIZE;
    head.insert(head.end(), variant, variant + NUMBERS);
    for (u32 part = 0; part < PART_SIZES.size(); ++part)
    {
      const u32 start = Common::swap32(record + part * 4), index = Common::swap32(variant + NUMBERS + part * 4);
      if (start >= size || index > size || start + index * PART_SIZES[part] >= size)
        return {};
      const u32 place = Common::swap32(address + start + index * PART_SIZES[part]);
      const u8* const bytes = reinterpret_cast<const u8*>(&place);
      head.insert(head.end(), bytes, bytes + sizeof(place));
    }
  }
  return head;
}

// For each arte its action, the number of its effect, two sizes, the record and the steps of the effect. Big endian.
bool Read(const std::vector<u8>& data, Ready& ready)
{
  size_t at = 0;
  for (size_t i = 0; i < ARTES.size(); ++i)
  {
    if (data.size() - at < 16)
      return false;
    const u32 action = Common::swap32(&data[at]), effect = Common::swap32(&data[at + 4]);
    const u32 size = Common::swap32(&data[at + 8]), steps = Common::swap32(&data[at + 12]);
    at += 16;
    const u32 address = OWN_START + static_cast<u32>(ready.own.size());
    if (action != ARTES[i].action || effect >= 138 || size % 4 != 0 || size > data.size() - at ||
        steps > data.size() - at - size || size > OWN_END - address)
    {
      return false;
    }
    Data& arte = ready.artes[i];
    arte = {address, MakeHead(&data[at], size, address), effect, {&data[at + size], &data[at + size] + steps}};
    if (arte.head.size() != RECORD_SIZE)
      return false;
    ready.own.insert(ready.own.end(), &data[at], &data[at] + size);
    at += size + steps;
  }
  return at == data.size();
}

Ready Prepare(const std::vector<u8>& data)
{
  const auto with_texts = [](const bool file) {
    Ready ready;
    ready.own.resize(OWN_RECORDS - OWN_START);
    for (size_t i = 0; i < ARTES.size(); ++i)
    {
      const std::string_view text = file ? ARTES[i].text : NO_FILE;
      std::copy_n(text.data(), std::min<size_t>(text.size(), TEXT_SIZE - 1), &ready.own[i * TEXT_SIZE]);
    }
    return ready;
  };
  if (!data.empty())
  {
    Ready ready = with_texts(true);
    if (Read(data, ready))
      return ready;
    ERROR_LOG_FMT(CORE, "The artes of later versions can't be used.");
  }
  return with_texts(false);
}

// Only replaces what is known, so that nothing else is damaged.
void Replace(const Core::CPUThreadGuard& guard, const u32 address, const u32 usual, const u32 wanted)
{
  if (wanted != usual && MMU::HostRead<u32>(guard, address) == usual)
    MMU::HostWrite<u32>(guard, wanted, address);
}

void Write(Memory::MemoryManager& memory, const u32 address, const std::vector<u8>& data)
{
  u8* const target = memory.GetPointerForRange(address, data.size());
  if (target && !std::equal(data.begin(), data.end(), target))
    std::copy(data.begin(), data.end(), target);
}

void FillBattle(const Core::CPUThreadGuard& guard, const Ready& ready, const bool own)
{
  auto& memory = guard.GetSystem().GetMemory();
  const u32 battle = MMU::HostRead<u32>(guard, BATTLE_POINTER);
  const u32 file = MMU::HostRead<u32>(guard, BATTLE_FILE);
  if (!IsIn(battle, 0x81200000, 0x500000) || !IsIn(file, 0x80003100, 0x1700000))
    return;
  const u32 records = MMU::HostRead<u32>(guard, battle + RECORDS);
  const u32 effects = MMU::HostRead<u32>(guard, battle + EFFECTS);
  if (!IsIn(records, 0x80003100, 0x17F0000) || records % 4 != 0)
    return;
  for (size_t i = 0; i < ARTES.size(); ++i)
  {
    const Arte& arte = ARTES[i];
    const Data& data = ready.artes[i];
    const u32 record = records + arte.action * RECORD_SIZE, similar = records + arte.similar * RECORD_SIZE;
    // Before and after a battle, this memory belongs to something else.
    constexpr u32 FIRST_POINTER = 12;
    if (!IsIn(MMU::HostRead<u32>(guard, similar + FIRST_POINTER), file, BATTLE_FILE_SIZE))
      return;
    const u32 now = MMU::HostRead<u32>(guard, record + FIRST_POINTER);
    if (now != 0 && !IsIn(now, file, BATTLE_FILE_SIZE) && !IsIn(now, OWN_START, OWN_END - OWN_START))
      return;
    const bool complete = own && data.record != 0;
    if (complete)
    {
      Write(memory, record, data.head);
      if (IsIn(effects, file, BATTLE_FILE_SIZE))
      {
        const u32 numbers = effects + MMU::HostRead<u16>(guard, effects + 16);
        const u32 steps = effects + MMU::HostRead<u16>(guard, effects + 10) + MMU::HostRead<u16>(guard, numbers + data.effect * 2);
        if (IsIn(steps, file, BATTLE_FILE_SIZE - static_cast<u32>(data.steps.size())))
          Write(memory, steps, data.steps);
      }
    }
    else if (const u8* const from = memory.GetPointerForRange(similar, RECORD_SIZE))
    {
      Write(memory, record, {from, from + RECORD_SIZE});
    }
    // They all use the same function, and so does the similar one.
    Replace(guard, FUNCTIONS + arte.action * 4, 0, MMU::HostRead<u32>(guard, FUNCTIONS + arte.similar * 4));
  }
}
}  // namespace

void SetData(std::vector<u8> data)
{
  Ready ready = Prepare(data);
  const std::lock_guard lock(s_mutex);
  s_ready = std::move(ready);
}

void ApplyFrame(const Core::CPUThreadGuard& guard, const bool battle)
{
  const std::lock_guard lock(s_mutex);
  if (!s_ready)
    return;
  const bool own = !Config::AreCheatsEnabled();
  if (own)
    Write(guard.GetSystem().GetMemory(), OWN_START, s_ready->own);
  for (u32 i = 0; i < ARTES.size(); ++i)
  {
    const Arte& arte = ARTES[i];
    const u32 entry = TABLE + arte.number * TABLE_ENTRY;
    if (MMU::HostRead<u32>(guard, entry) != arte.action << 16)
      return;
    Replace(guard, entry + TABLE_KIND, arte.usual_kind, arte.kind);
    Replace(guard, entry + TABLE_VALUE, arte.usual_value, arte.value);
    Replace(guard, entry + TABLE_POWER, 0, arte.power);
    if (own)
      Replace(guard, entry + TABLE_TEXT, NO_TEXT, OWN_START + i * TEXT_SIZE);
  }
  if (battle)
    FillBattle(guard, *s_ready, own);
}
}  // namespace SymphoniaLaterArtes
