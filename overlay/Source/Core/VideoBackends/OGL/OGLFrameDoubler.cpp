// SPDX-License-Identifier: GPL-2.0-or-later

#include "VideoBackends/OGL/OGLFrameDoubler.h"

#ifdef ANDROID

#include <algorithm>
#include <chrono>
#include <cmath>
#include <utility>

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <android/log.h>

#include "Common/GL/GLContext.h"
#include "Common/GL/GLExtensions/GLExtensions.h"
#include "Common/GL/GLUtil.h"

#include "Core/Config/StaticRecompSettings.h"
#include "Core/System.h"

#include "VideoBackends/OGL/OGLTexture.h"

#include "VideoCommon/PerformanceMetrics.h"
#include "VideoCommon/VideoConfig.h"

#define DOUBLER_LOG(...) __android_log_print(ANDROID_LOG_INFO, "FrameDoubler", __VA_ARGS__)

namespace OGL
{
namespace
{
constexpr double MS = 1e6;
// Finished pictures wait this long, so that small delays in the game don't reach the screen.
constexpr double CUSHION = 3 * MS;
constexpr s64 PAUSE = 5'000'000'000;

using ExtrapolateFn = void (*)(GLuint, GLuint, GLuint, GLfloat);
using PresentationTimeFn = EGLBoolean (*)(EGLDisplay, EGLSurface, khronos_stime_nanoseconds_t);
using CompositorTimingFn = EGLBoolean (*)(EGLDisplay, EGLSurface, EGLint, const EGLint*,
                                          khronos_stime_nanoseconds_t*);
constexpr EGLint TIMESTAMPS = 0x3430;          // EGL_TIMESTAMPS_ANDROID
constexpr EGLint COMPOSITE_INTERVAL = 0x3432;  // EGL_COMPOSITE_INTERVAL_ANDROID

ExtrapolateFn s_extrapolate;
PresentationTimeFn s_presentation_time;
CompositorTimingFn s_compositor_timing;

s64 Now()
{
  return std::chrono::duration_cast<std::chrono::nanoseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}

void ShowAt(double time)
{
  s_presentation_time(eglGetCurrentDisplay(), eglGetCurrentSurface(EGL_DRAW),
                      static_cast<khronos_stime_nanoseconds_t>(time));
}
}  // namespace

bool FrameDoubler::IsSupported()
{
  return GLExtensions::Supports("GL_QCOM_frame_extrapolation");
}

bool FrameDoubler::Start(GLContext* context)
{
  if (m_failed)
    return false;
  if (!s_extrapolate)
  {
    if (IsSupported())
    {
      s_extrapolate =
          reinterpret_cast<ExtrapolateFn>(context->GetFuncAddress("glExtrapolateTex2DQCOM"));
    }
    s_presentation_time = reinterpret_cast<PresentationTimeFn>(
        context->GetFuncAddress("eglPresentationTimeANDROID"));
    s_compositor_timing = reinterpret_cast<CompositorTimingFn>(
        context->GetFuncAddress("eglGetCompositorTimingANDROID"));
  }
  if (!s_extrapolate || !s_presentation_time)
  {
    DOUBLER_LOG("not supported here: extrapolation %d, presentation time %d", !!s_extrapolate,
                !!s_presentation_time);
    m_failed = true;
    return false;
  }
  // Without this, a newer picture could replace one that hasn't been shown yet.
  context->SwapInterval(1);
  m_running = true;
  m_pictures = 0;
  m_last = 0;
  m_period = 0;
  m_cost = 0;
  m_slow = 0;
  m_odd = 0;
  m_paused_until = 0;
  m_surface = nullptr;
  m_report_start = 0;
  DOUBLER_LOG("started");
  return true;
}

void FrameDoubler::Stop(GLContext* context)
{
  glDeleteFramebuffers(3, m_framebuffers.data());
  glDeleteTextures(3, m_textures.data());
  m_textures = {};
  m_framebuffers = {};
  m_width = m_height = 0;
  m_running = false;
  g_shown_pictures = 0;
  context->SwapInterval(g_ActiveConfig.bVSyncActive);
  DOUBLER_LOG("stopped");
}

bool FrameDoubler::Prepare(u32 width, u32 height)
{
  if (width == m_width && height == m_height)
    return true;
  glDeleteFramebuffers(3, m_framebuffers.data());
  glDeleteTextures(3, m_textures.data());
  glGenFramebuffers(3, m_framebuffers.data());
  glGenTextures(3, m_textures.data());
  glActiveTexture(GL_MUTABLE_TEXTURE_INDEX);
  bool complete = true;
  for (size_t i = 0; i < m_textures.size(); ++i)
  {
    glBindTexture(GL_TEXTURE_2D, m_textures[i]);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glBindFramebuffer(GL_FRAMEBUFFER, m_framebuffers[i]);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, m_textures[i], 0);
    complete &= glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
  }
  glBindTexture(GL_TEXTURE_2D, 0);
  m_width = width;
  m_height = height;
  m_pictures = 0;
  DOUBLER_LOG("pictures of %ux%u, complete %d", width, height, complete);
  return complete;
}

void FrameDoubler::Copy(u32 from, u32 to) const
{
  glBindFramebuffer(GL_READ_FRAMEBUFFER, from);
  glBindFramebuffer(GL_DRAW_FRAMEBUFFER, to);
  glDisable(GL_SCISSOR_TEST);
  glBlitFramebuffer(0, 0, m_width, m_height, 0, 0, m_width, m_height, GL_COLOR_BUFFER_BIT,
                    GL_NEAREST);
  glEnable(GL_SCISSOR_TEST);
}

void FrameDoubler::Report(s64 now)
{
  if (m_report_start == 0)
    m_report_start = now;
  const double seconds = (now - m_report_start) / 1e9;
  if (seconds < 2)
    return;

  const EGLDisplay display = eglGetCurrentDisplay();
  const EGLSurface surface = eglGetCurrentSurface(EGL_DRAW);
  khronos_stime_nanoseconds_t interval = 0;
  if (s_compositor_timing)
  {
    eglSurfaceAttrib(display, surface, TIMESTAMPS, EGL_TRUE);
    if (!s_compositor_timing(display, surface, 1, &COMPOSITE_INTERVAL, &interval))
      interval = 0;
    eglGetError();
  }
  m_screen_period = static_cast<double>(interval);

  g_shown_pictures = static_cast<int>(std::lround((m_finished + m_predicted) / seconds));
  DOUBLER_LOG("finished %.1f/s, predicted %.1f/s, extra work %.2f ms, screen %.1f Hz, speed %.0f%%, "
              "pauses %d",
              m_finished / seconds, m_predicted / seconds, m_cost / MS,
              interval > 0 ? 1e9 / interval : 0.0, Core::System::GetInstance().GetPerfMetrics().GetSpeed() * 100, m_pauses);
  m_report_start = now;
  m_finished = m_predicted = 0;
}

bool FrameDoubler::Present(GLContext* context, u32 width, u32 height)
{
  if (!Config::Get(Config::SYMPHONIA_FRAME_DOUBLING))
  {
    if (m_running)
      Stop(context);
    return false;
  }
  if (!m_running && !Start(context))
    return false;

  const s64 now = Now();
  if (m_surface != eglGetCurrentSurface(EGL_DRAW))
  {
    m_surface = eglGetCurrentSurface(EGL_DRAW);
    m_pictures = 0;
  }
  Report(now);

  // How regularly do pictures arrive?
  const double interval = static_cast<double>(now - m_last);
  m_last = now;
  const bool fits = m_period > 0 && std::abs(interval - m_period) < m_period * 0.4;
  if (fits)
  {
    m_period += (interval - m_period) * 0.05;
    m_odd = 0;
  }
  else if (m_period == 0 || ++m_odd >= 4)
  {
    // Not a hiccup: the game changed its pace.
    m_period = interval;
    m_odd = 0;
  }
  // After a hiccup, carry on at the same pace.
  const bool steady = m_period > 0 && interval < m_period * 3;
  m_ideal += m_period;
  const double late = now - m_ideal;
  m_ideal = !steady || std::abs(late) > m_period / 2 ? now : m_ideal + late * 0.1;

  // 60 and 30 pictures a second. Fast forward is quicker, loading slower.
  const bool useful = steady && m_period > 14 * MS && m_period < 40 * MS;
  // A screen that can't show more would hold the game back.
  const bool screen_fits = m_screen_period == 0 || m_screen_period < m_period * 0.6;
  if (now >= m_paused_until && useful && Core::System::GetInstance().GetPerfMetrics().GetSpeed() < 0.95)
    ++m_slow;
  else if (m_slow > 0)
    --m_slow;

  if (!Prepare(width, height))
  {
    m_failed = true;
    Stop(context);
    return false;
  }

  while (glGetError() != GL_NO_ERROR)
  {
  }
  m_current ^= 1;
  Copy(0, m_framebuffers[m_current]);
  m_pictures = std::min(m_pictures + 1, 2u);

  glBindFramebuffer(GL_FRAMEBUFFER, 0);
  if (steady)
    ShowAt(m_ideal + CUSHION);
  context->Swap();
  ++m_finished;

  if (m_pictures == 2 && useful && screen_fits && now >= m_paused_until)
  {
    // After a longer gap the pictures may be further apart, so look ahead less.
    const float ahead = static_cast<float>(0.5 * std::min(1.0, m_period / interval));
    s_extrapolate(m_textures[m_current ^ 1], m_textures[m_current], m_textures[2], ahead);
    Copy(m_framebuffers[2], 0);
    if (const GLenum error = glGetError(); error != GL_NO_ERROR)
    {
      DOUBLER_LOG("prediction failed: %x", error);
      m_failed = true;
      glBindFramebuffer(GL_FRAMEBUFFER, 0);
      Stop(context);
      return true;
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    ShowAt(m_ideal + CUSHION + m_period / 2);
    context->Swap();
    ++m_predicted;

    // This includes any wait for a free picture.
    m_cost += (static_cast<double>(Now() - now) - m_cost) * 0.05;
    if (m_cost > m_period * 0.6 || m_slow > 45)
    {
      // Speed comes first. Tries again later.
      m_paused_until = Now() + PAUSE;
      m_cost = 0;
      m_slow = 0;
      ++m_pauses;
    }
  }
  return true;
}
}  // namespace OGL

#endif
