// SPDX-License-Identifier: GPL-2.0-or-later
#include "Core/SymphoniaFiles.h"

#include <algorithm>
#include <vector>

#include "Common/StringUtil.h"
#include "Common/Swap.h"
#include "Core/HW/Memmap.h"
#include "Core/Symphonia.h"
#include "Core/SymphoniaExtras.h"
#include "Core/SymphoniaVoices.h"
#include "Core/System.h"
#include "DiscIO/Volume.h"

namespace SymphoniaFiles
{
bool ForEach(const DiscIO::Volume& disc, const std::function<void(const std::string&, const Entry&)>& found)
{
  constexpr u32 ENTRY = 12, MOST = 0x100000;
  const auto at = disc.ReadSwapped<u32>(0x424, DiscIO::PARTITION_NONE);
  const auto size = disc.ReadSwapped<u32>(0x428, DiscIO::PARTITION_NONE);
  if (!at || !size || *size < ENTRY || *size > MOST)
    return false;
  std::vector<u8> table(*size);
  if (!disc.Read(*at, *size, table.data(), DiscIO::PARTITION_NONE))
    return false;
  const u32 count = Common::swap32(&table[8]);
  if (count > *size / ENTRY)
    return false;
  std::string folder;
  u32 folder_end = 0;
  for (u32 i = 1; i < count; ++i)
  {
    const u8* const entry = &table[i * ENTRY];
    const u32 name_at = count * ENTRY + (Common::swap32(entry) & 0xFFFFFF);
    if (name_at >= *size)
      return false;
    std::string name(table.begin() + name_at, std::find(table.begin() + name_at, table.end(), u8{0}));
    // The Japanese disc has the folders in capitals.
    Common::ToLower(&name);
    if (i >= folder_end)
      folder.clear();
    if (entry[0] != 0)
    {
      folder += name + '/';
      folder_end = std::max(folder_end, Common::swap32(entry + 8));
      continue;
    }
    found(folder + name, {i, {Common::swap32(entry + 4), Common::swap32(entry + 8)}});
  }
  return true;
}

u8* Ram(Core::System& system, u32 address, u32 size)
{
  auto& memory = system.GetMemory();
  if (address < 0x80000000 || address - 0x80000000 > memory.GetRamSizeReal() - size)
    return nullptr;
  return memory.GetRAM() + (address - 0x80000000);
}

bool Redirect(Core::System& system, const Entry& file, const Place& wanted)
{
  constexpr u32 TABLE = 0x80000038, ENTRY = 12;
  // 4 bytes for the name, then the offset and the size
  u8* const entry = Ram(system, Common::swap32(Ram(system, TABLE, 4)) + file.index * ENTRY, ENTRY);
  if (!entry)
    return false;
  const Place now = {Common::swap32(entry + 4), Common::swap32(entry + 8)};
  if (now == wanted || (now != file.place && !Owns(now.offset)))
    return false;
  const u32 words[] = {Common::swap32(wanted.offset), Common::swap32(wanted.size)};
  std::copy_n(reinterpret_cast<const u8*>(words), sizeof(words), entry + 4);
  return true;
}

void SetDisc(const DiscIO::Volume& disc)
{
  SymphoniaVoices::SetDisc(disc);
  SymphoniaExtras::SetDisc(disc);
}

void ApplyFrame(const Core::CPUThreadGuard& guard)
{
  SymphoniaVoices::ApplyFrame(guard);
  SymphoniaExtras::ApplyFrame(guard);
}

bool Owns(u64 offset)
{
  return offset >= VOICES_START && offset < EXTRAS_END && Symphonia::IsSymphonia();
}

void Read(u64 offset, u32 length, u8* out)
{
  if (offset >= EXTRAS_START)
    SymphoniaExtras::Read(offset - EXTRAS_START, length, out);
  else
    SymphoniaVoices::Read(offset, length, out);
}
}  // namespace SymphoniaFiles
