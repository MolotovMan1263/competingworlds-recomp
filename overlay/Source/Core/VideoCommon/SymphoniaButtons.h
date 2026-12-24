// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include <memory>

class TextureInfo;

namespace VideoCommon
{
class CustomTextureData;
}

// Shows the buttons of another gamepad in the prompts of Tales of Symphonia (GQSEAF).
namespace SymphoniaButtons
{
struct Result
{
  // What to show instead of the game's picture, or null to change nothing.
  std::shared_ptr<VideoCommon::CustomTextureData> data;
  // Whether nothing of the texture pack's picture is used in it.
  bool is_whole_picture = false;
};

// pack is what a texture pack has for this picture, or null. It isn't changed.
Result Replace(const TextureInfo& texture_info, const VideoCommon::CustomTextureData* pack);
}  // namespace SymphoniaButtons
