// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include "Common/CommonTypes.h"
#include "VideoCommon/OpcodeDecoding.h"

class VertexLoaderBase;

namespace Symphonia
{
// Notes where the game copied the screen to, so that WidenSheets can recognise those textures.
void OnScreenCopy(u32 address);

// In Tales of Symphonia's widescreen mode, stretches 2D sheets that cover the whole original picture
// (dimming, fades, copies of the screen) so that they also cover the sides.
void WidenSheets(const VertexLoaderBase* loader, OpcodeDecoder::Primitive primitive, u8* vertices,
                 int count);
}  // namespace Symphonia
