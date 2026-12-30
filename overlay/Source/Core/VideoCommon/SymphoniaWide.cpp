// SPDX-License-Identifier: GPL-2.0-or-later
#include "VideoCommon/SymphoniaWide.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <set>
#include <string>

#include "Core/Symphonia.h"
#include "VideoCommon/BPMemory.h"
#include "VideoCommon/CPMemory.h"
#include "VideoCommon/VertexLoaderBase.h"
#include "VideoCommon/XFMemory.h"

namespace Symphonia
{
namespace
{
// Width of the original picture
constexpr float WIDTH = 640.0f;

// Where the game recently copied the screen to.
std::array<u32, 16> s_copies{};
size_t s_next_copy = 0;

bool IsScreenCopy(u32 address)
{
  return std::find(s_copies.begin(), s_copies.end(), address) != s_copies.end();
}

// The game also draws plain sheets with a single spot of a large picture as their colour.
bool IsOneSpot(const PortableVertexDeclaration& decl, const u8* vertices, int count)
{
  const auto& uv = decl.texcoords[0];
  if (!uv.enable || uv.type != ComponentFormat::Float)
    return false;
  for (int i = 1; i < count; ++i)
  {
    if (std::memcmp(vertices + uv.offset, vertices + i * decl.stride + uv.offset,
                    uv.components * sizeof(float)) != 0)
    {
      return false;
    }
  }
  return true;
}
}  // namespace

void OnScreenCopy(u32 address)
{
  if (IsScreenCopy(address))
    return;
  s_copies[s_next_copy] = address;
  s_next_copy = (s_next_copy + 1) % s_copies.size();
}

void WidenSheets(const VertexLoaderBase* loader, OpcodeDecoder::Primitive primitive, u8* vertices,
                 int count)
{
  using enum OpcodeDecoder::Primitive;
  // Only widescreen mode uses this projection. It shows more than 640 of the game's units.
  const auto& projection = xfmem.projection;
  const float shown = PictureWidth();
  if (shown <= WIDTH || projection.type != ProjectionType::Orthographic ||
      std::abs(projection.rawProjection[0] - 2.0f / shown) > 0.000001f)
  {
    return;
  }
  const bool quads = primitive == GX_DRAW_QUADS || primitive == GX_DRAW_QUADS_2;
  const bool lines = primitive == GX_DRAW_LINES;
  const bool shard = primitive == GX_DRAW_TRIANGLE_STRIP && count == 3;
  if (!quads && !lines && !shard &&
      !(count == 4 && (primitive == GX_DRAW_TRIANGLE_STRIP || primitive == GX_DRAW_TRIANGLE_FAN)))
  {
    return;
  }
  const auto& decl = loader->m_native_vtx_decl;
  const float* m = &xfmem.posMatrices[g_main_cp_state.matrix_index_a.PosNormalMtxIdx * 4];
  if (decl.posmtx.enable || m[0] == 0.0f || m[1] != 0.0f || m[2] != 0.0f)
    return;

  const bool textured = bpmem.genMode.numtexgens != 0;
  const auto& unit = bpmem.tex.GetUnit(bpmem.tevorders[0].getTexMap(0));
  const u32 texture = unit.texImage3.image_base << 5;
  // Small patterns, such as the tint behind the menus
  const bool pattern = unit.texImage0.width < 64 && unit.texImage0.height < 64;
  const float left = (-1.0f - projection.rawProjection[1]) / projection.rawProjection[0];
  const float right = (1.0f - projection.rawProjection[1]) / projection.rawProjection[0];

  if (shard)
  {
    // The picture that breaks when a battle starts: single triangles, each with its part of a copy
    // of the whole screen.
    const auto& uv = decl.texcoords[0];
    if (!textured || !IsScreenCopy(texture) || unit.texImage0.width + 1 < WIDTH || !uv.enable ||
        uv.type != ComponentFormat::Float)
    {
      return;
    }
    // The game spreads them over 640, but divides by the wide width to find their part of the
    // picture.
    const float wider = (right - left) / WIDTH;
    for (int i = 0; i < 3; ++i)
    {
      u8* const vertex = vertices + i * decl.stride;
      float x, u;
      std::memcpy(&x, vertex + decl.position.offset, sizeof(x));
      std::memcpy(&u, vertex + uv.offset, sizeof(u));
      x = (left + (m[0] * x + m[3]) * wider - m[3]) / m[0];
      u *= wider;
      std::memcpy(vertex + decl.position.offset, &x, sizeof(x));
      std::memcpy(vertex + uv.offset, &u, sizeof(u));
    }
    return;
  }

  if (lines)
  {
    // The fade after a battle: plain level lines that grow from one edge of the picture to the
    // other.
    for (int first = 0; first + 2 <= count; first += 2)
    {
      u8* const line = vertices + first * decl.stride;
      std::array<std::array<float, 2>, 2> at;
      for (int i = 0; i < 2; ++i)
        std::memcpy(at[i].data(), line + i * decl.stride + decl.position.offset, sizeof(at[i]));
      const float a = m[0] * at[0][0] + m[3], b = m[0] * at[1][0] + m[3];
      const bool from_edge =
          std::abs(std::min(a, b)) <= 1.0f || std::abs(std::max(a, b) - WIDTH) <= 1.0f;
      if (at[0][1] != at[1][1] || !from_edge || (textured && !IsOneSpot(decl, line, 2)))
        continue;
      for (int i = 0; i < 2; ++i)
      {
        const float x = left + (i == 0 ? a : b) * (right - left) / WIDTH;
        const float value = (x - m[3]) / m[0];
        std::memcpy(line + i * decl.stride + decl.position.offset, &value, sizeof(float));
      }
    }
    return;
  }

  for (int first = 0; first + 4 <= count; first += 4)
  {
    std::array<float, 4> x;
    for (int i = 0; i < 4; ++i)
    {
      std::memcpy(&x[i], vertices + (first + i) * decl.stride + decl.position.offset,
                  sizeof(float));
      x[i] = m[0] * x[i] + m[3];
    }
    const auto [lo, hi] = std::minmax_element(x.begin(), x.end());
    if (*lo > 1.0f || *hi < WIDTH - 1.0f)
      continue;
    // Pictures that were drawn for the original shape have to keep it.
    const bool widen = !textured || pattern || IsScreenCopy(texture) ||
                       IsOneSpot(decl, vertices + first * decl.stride, 4);

    static const bool trace = std::getenv("SYMPHONIA_TRACE_2D") != nullptr;
    if (trace)
    {
      const auto& image = unit.texImage0;
      std::array<float, 4> y{};
      for (int i = 0; i < 4; ++i)
        std::memcpy(&y[i], vertices + (first + i) * decl.stride + decl.position.offset + 4, 4);
      char s[200];
      std::snprintf(
          s, sizeof(s), "[2d] %s x %.0f..%.0f y %.0f..%.0f tex %d %08x %dx%d proj %.2f n %d",
          widen ? "WIDEN" : "keep ", *lo, *hi, *std::min_element(y.begin(), y.end()),
          *std::max_element(y.begin(), y.end()), int(textured), texture, int(image.width) + 1,
          int(image.height) + 1, projection.rawProjection[1], count);
      static std::set<std::string> seen;
      if (seen.size() < 3000 && seen.insert(s).second)
        std::fprintf(stderr, "%s\n", s);
    }
    if (!widen)
      continue;
    const float old_lo = *lo, old_hi = *hi;
    for (int i = 0; i < 4; ++i)
    {
      if (x[i] != old_lo && x[i] != old_hi)
        continue;
      const float edge = x[i] == old_lo ? std::min(left, old_lo) : std::max(right, old_hi);
      const float value = (edge - m[3]) / m[0];
      std::memcpy(vertices + (first + i) * decl.stride + decl.position.offset, &value,
                  sizeof(float));
    }
  }
}
}  // namespace Symphonia
