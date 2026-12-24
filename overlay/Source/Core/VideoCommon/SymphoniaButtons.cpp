// SPDX-License-Identifier: GPL-2.0-or-later
#include "VideoCommon/SymphoniaButtons.h"

#include <algorithm>
#include <array>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include <xxhash.h>

#include "Common/CommonTypes.h"
#include "Common/StringUtil.h"
#include "Core/Config/StaticRecompSettings.h"
#include "Core/Config/ConfigManager.h"
#include "VideoCommon/Assets/CustomTextureData.h"
#include "VideoCommon/SymphoniaButtonArt.h"
#include "VideoCommon/TextureDecoder.h"
#include "VideoCommon/TextureInfo.h"

namespace SymphoniaButtons
{
namespace
{
constexpr u32 SIZE = 24;
using Pixels = std::array<u32, SIZE * SIZE>;  // R, G, B, A in memory

// The order of the inputs in the setting, after the kind of gamepad.
enum Control : u32
{
  A,
  B,
  X,
  Y,
  Z,
  L,
  R,
  START,
  STICK,
  C_STICK,
  D_PAD,
  CONTROLS,
};

struct Prompt
{
  u64 hash;
  Control control;
  // How it is held: "" or " down" for a button, "" or a direction for the others.
  std::string_view way;
};

// The pictures of 24 x 24 pixels, which the menus use.
constexpr Prompt PROMPTS[] = {
    {0x56574c8c0f5528a2, STICK, ""},         {0xcc69e66852c9463e, STICK, "_up"},
    {0x90c1213f36485a08, STICK, "_down"},    {0x424bbc9c8d1a4202, STICK, "_right"},
    {0xce913b272ba376b3, STICK, "_left"},    {0xb098c63acf3b4489, A, ""},
    {0xa1b2e447dde569bf, A, " down"},        {0xa2ed51834d151f13, B, ""},
    {0x9b1b36f5c0c16cf9, B, " down"},        {0xacc7118138865a25, X, ""},
    {0x6bec5769ffbb45d6, X, " down"},        {0x6ac579026a47c830, Y, ""},
    {0xbbbef863a3da5078, Y, " down"},        {0xfbf25c4deded8faa, L, ""},
    {0xbff09604ab60e943, L, " down"},        {0x96a30e0ea4ec9123, R, ""},
    {0xe9d7d089e5f55684, R, " down"},        {0x75abd9a1c5a36066, START, ""},
    {0xed4dcedd2056c135, START, " down"},    {0xa7a13541e36372a6, Z, ""},
    {0x039924dd027403fe, Z, " down"},        {0x7da5cec2fb797aa5, C_STICK, ""},
    {0x3ba05937b1eb116e, C_STICK, "_up"},    {0x5e119853e7c38610, C_STICK, "_down"},
    {0xec92e5b0c4621cab, D_PAD, ""},         {0x4b571ddefbedbdc7, D_PAD, "_up"},
    {0xbea19ac7e8a7cf7a, D_PAD, "_down"},    {0xe89eebb785110227, D_PAD, "_right"},
    {0x1df5002d7813891f, D_PAD, "_left"},
};

// The picture with the pieces of "Talk" and other prompts outside of the menus.
constexpr u64 SHEET = 0x1671cc9e04640d87;
constexpr u32 SHEET_SIZE = 256;
struct Spot
{
  u32 x, y;
  Control control;
  std::string_view way;
};
constexpr Spot SPOTS[] = {
    {192, 152, A, ""},     {192, 176, A, " down"}, {224, 152, STICK, ""},
    {224, 176, STICK, ""}, {232, 48, Z, ""},       {232, 72, Z, " down"},
};

// False if the setting has no picture for this control, so the original one stays.
bool Draw(const std::vector<std::string>& setting, Control control, std::string_view way,
          Pixels* out)
{
  const std::string& input = setting[1 + control];
  const bool has_ways = input == "LS" || input == "RS" || input == "DPAD";
  // A stick can't be shown as a button, and the other way around.
  if (has_ways != (control >= STICK))
    return false;
  const std::string name = (has_ways ? "" : setting[0] + " ") + input + std::string(way);
  const auto* picture = std::ranges::find(PICTURES, name, &Picture::name);
  if (picture == std::end(PICTURES))
    return false;

  for (size_t i = 0; i < out->size(); ++i)
  {
    const char c = picture->pixels[i];
    if (c == '.')
    {
      (*out)[i] = 0;
      continue;
    }
    const u32 rgb = COLORS[c >= 'a' ? c - 'a' + 26 : c >= 'A' ? c - 'A' : c - '0' + 52];
    (*out)[i] = 0xff000000 | (rgb & 0xff) << 16 | (rgb & 0xff00) | rgb >> 16;
  }
  return true;
}

std::shared_ptr<VideoCommon::CustomTextureData> MakePicture(u32 width, u32 height,
                                                            AbstractTextureFormat format,
                                                            size_t bytes)
{
  auto data = std::make_shared<VideoCommon::CustomTextureData>();
  auto& level = data->m_slices.emplace_back().m_levels.emplace_back();
  level.data = Common::UniqueBuffer<u8>(bytes);
  level.format = format;
  level.width = width;
  level.height = height;
  level.row_length = width;
  return data;
}

// A BC7 block (mode 6) with a single color.
std::array<u8, 16> MakeBlock(u32 color)
{
  std::array<u64, 2> bits{};
  u32 at = 0;
  const auto put = [&](u64 value, u32 count) {
    for (u32 i = 0; i < count; ++i, ++at)
      bits[at / 64] |= (value >> i & 1) << at % 64;
  };
  put(0x40, 7);
  for (u32 channel = 0; channel < 4; ++channel)
  {
    const u32 value = color >> (channel * 8) & 0xff;
    put(value >> 1, 7);
    put(value >> 1, 7);
  }
  const u32 lowest_bit = color >> 24 & 1;
  put(lowest_bit, 1);
  put(lowest_bit, 1);
  std::array<u8, 16> block;
  std::memcpy(block.data(), bits.data(), block.size());
  return block;
}

// The largest picture of the pack, if the buttons can be drawn into it.
const VideoCommon::CustomTextureData::ArraySlice::Level*
FindSheet(const VideoCommon::CustomTextureData* pack)
{
  if (!pack || pack->m_slices.empty() || pack->m_slices[0].m_levels.empty())
    return nullptr;
  const auto& level = pack->m_slices[0].m_levels[0];
  const u32 scale = level.width / SHEET_SIZE;
  if (scale == 0 || level.width != scale * SHEET_SIZE || level.height != level.width ||
      level.row_length != level.width)
  {
    return nullptr;
  }
  const size_t pixels = size_t(level.width) * level.height;
  if (level.format == AbstractTextureFormat::RGBA8 && level.data.size() >= pixels * 4)
    return &level;
  if (level.format == AbstractTextureFormat::BPTC && scale % 4 == 0 && level.data.size() >= pixels)
    return &level;
  return nullptr;
}

std::shared_ptr<VideoCommon::CustomTextureData>
DrawSheet(const std::vector<std::string>& setting, const TextureInfo& texture_info,
          const VideoCommon::CustomTextureData* pack)
{
  std::vector<std::pair<const Spot*, Pixels>> buttons;
  for (const Spot& spot : SPOTS)
  {
    Pixels pixels;
    if (Draw(setting, spot.control, spot.way, &pixels))
      buttons.emplace_back(&spot, pixels);
  }
  if (buttons.empty())
    return nullptr;

  std::shared_ptr<VideoCommon::CustomTextureData> data;
  if (const auto* sheet = FindSheet(pack))
  {
    data = MakePicture(sheet->width, sheet->height, sheet->format, sheet->data.size());
    std::memcpy(data->m_slices[0].m_levels[0].data.data(), sheet->data.data(), sheet->data.size());
  }
  else
  {
    data = MakePicture(SHEET_SIZE, SHEET_SIZE, AbstractTextureFormat::RGBA8,
                       SHEET_SIZE * SHEET_SIZE * 4);
    TexDecoder_Decode(data->m_slices[0].m_levels[0].data.data(), texture_info.GetData(), SHEET_SIZE,
                      SHEET_SIZE, texture_info.GetTextureFormat(), texture_info.GetTlutAddress(),
                      texture_info.GetTlutFormat());
  }

  auto& level = data->m_slices[0].m_levels[0];
  const bool has_blocks = level.format == AbstractTextureFormat::BPTC;
  // Cells are pixels or blocks of 4 x 4 pixels.
  const u32 cells = has_blocks ? level.width / 4 : level.width;
  const u32 scale = cells / SHEET_SIZE;
  const size_t bytes = has_blocks ? 16 : 4;
  for (const auto& [spot, pixels] : buttons)
  {
    for (u32 y = 0; y < SIZE * scale; ++y)
    {
      for (u32 x = 0; x < SIZE * scale; ++x)
      {
        const u32 color = pixels[y / scale * SIZE + x / scale];
        u8* const to =
            level.data.data() + (size_t(spot->y * scale + y) * cells + spot->x * scale + x) * bytes;
        if (has_blocks)
          std::memcpy(to, MakeBlock(color).data(), bytes);
        else
          std::memcpy(to, &color, bytes);
      }
    }
  }
  return data;
}
}  // namespace

Result Replace(const TextureInfo& texture_info, const VideoCommon::CustomTextureData* pack)
{
  const u32 width = texture_info.GetRawWidth(), height = texture_info.GetRawHeight();
  const TextureFormat format = texture_info.GetTextureFormat();
  const bool is_prompt = width == SIZE && height == SIZE && format == TextureFormat::C4;
  const bool is_sheet =
      width == SHEET_SIZE && height == SHEET_SIZE && format == TextureFormat::CMPR;
  if ((!is_prompt && !is_sheet) || !texture_info.IsDataValid() || texture_info.IsFromTmem())
    return {};

  const std::string text = Config::Get(Config::SYMPHONIA_BUTTONS);
  if (text.empty() || SConfig::GetInstance().GetGameID() != "GQSEAF")
    return {};
  const std::vector<std::string> setting = SplitString(text, ' ');
  if (setting.size() != 1 + CONTROLS)
    return {};

  const u64 hash = XXH64(texture_info.GetData(), texture_info.GetTextureSize(), 0);
  if (is_sheet)
    return {hash == SHEET ? DrawSheet(setting, texture_info, pack) : nullptr, false};

  const auto* prompt = std::ranges::find(PROMPTS, hash, &Prompt::hash);
  Pixels pixels;
  if (prompt == std::end(PROMPTS) || !Draw(setting, prompt->control, prompt->way, &pixels))
    return {};
  auto data = MakePicture(SIZE, SIZE, AbstractTextureFormat::RGBA8, sizeof(pixels));
  std::memcpy(data->m_slices[0].m_levels[0].data.data(), pixels.data(), sizeof(pixels));
  return {std::move(data), true};
}
}  // namespace SymphoniaButtons
