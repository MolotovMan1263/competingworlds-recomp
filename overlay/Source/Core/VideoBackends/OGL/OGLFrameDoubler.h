// SPDX-License-Identifier: GPL-2.0-or-later

#pragma once

#include <array>

#include "Common/CommonTypes.h"

class GLContext;

namespace OGL
{
// Shows a predicted picture halfway between two finished ones, with GL_QCOM_frame_extrapolation.
class FrameDoubler
{
public:
  static bool IsSupported();

  // Shows the finished back buffer and, if all is well, a predicted picture after it.
  // Returns false without showing anything while the option is off.
  bool Present(GLContext* context, u32 width, u32 height);

private:
  bool Start(GLContext* context);
  void Stop(GLContext* context);
  bool Prepare(u32 width, u32 height);
  void Copy(u32 from, u32 to) const;
  void Report(s64 now);

  bool m_running = false;
  bool m_failed = false;

  void* m_surface = nullptr;
  std::array<u32, 3> m_textures{};  // two finished pictures and the predicted one
  std::array<u32, 3> m_framebuffers{};
  u32 m_width = 0;
  u32 m_height = 0;
  u32 m_current = 0;
  u32 m_pictures = 0;  // how many finished ones are kept, up to 2

  s64 m_last = 0;
  s64 m_paused_until = 0;
  double m_period = 0;
  double m_ideal = 0;
  double m_cost = 0;
  double m_screen_period = 0;
  int m_slow = 0;
  int m_odd = 0;  // intervals in a row that didn't fit the period

  s64 m_report_start = 0;
  int m_finished = 0;
  int m_predicted = 0;
  int m_pauses = 0;
};
}  // namespace OGL
