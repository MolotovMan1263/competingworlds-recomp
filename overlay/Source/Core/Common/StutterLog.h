// Copyright 2026 Dolphin Emulator Project
// SPDX-License-Identifier: GPL-2.0-or-later

#pragma once

#include <array>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <utility>

#ifdef ANDROID
#include <android/log.h>
#endif

#include "Common/CommonTypes.h"

// Finds stutters, moments that took longer than they did in the game, and what held it up.
// Android writes them to the system log. Elsewhere, set SYMPHONIA_STUTTERS to print them.
namespace StutterLog
{
enum class Cause
{
  Shader,
  Texture,
  Disc,
  Count
};

struct Tally
{
  std::atomic<u32> microseconds{};
  std::atomic<u32> count{};
};

inline std::array<Tally, static_cast<size_t>(Cause::Count)> s_tallies;
// Shaders sent to the background, and draws left out because theirs wasn't ready.
inline std::atomic<u32> s_queued{};
inline std::atomic<u32> s_left_out{};
inline std::atomic<bool> s_restart{true};

template <typename... Args>
void Write(const char* format, Args... args)
{
#ifdef ANDROID
  __android_log_print(ANDROID_LOG_INFO, "Stutter", format, args...);
#else
  static const bool s_enabled = std::getenv("SYMPHONIA_STUTTERS") != nullptr;
  if (!s_enabled)
    return;
  char line[256];
  std::snprintf(line, sizeof(line), format, args...);
  std::fprintf(stderr, "Stutter: %s\n", line);
#endif
}

// Counts the time until it goes out of scope.
class Timer
{
public:
  explicit Timer(Cause cause) : m_tally(s_tallies[static_cast<size_t>(cause)]) {}
  ~Timer()
  {
    const auto time = std::chrono::steady_clock::now() - m_start;
    m_tally.microseconds +=
        static_cast<u32>(std::chrono::duration_cast<std::chrono::microseconds>(time).count());
    ++m_tally.count;
  }
  Timer(const Timer&) = delete;
  Timer& operator=(const Timer&) = delete;

private:
  Tally& m_tally;
  std::chrono::steady_clock::time_point m_start = std::chrono::steady_clock::now();
};

// Called by the CPU thread for each part of a command that the drive has finished.
inline void OnDiscRead(u32 bytes, u64 microseconds, bool last)
{
  static u32 s_bytes = 0, s_parts = 0;
  static u64 s_longest = 0;
  s_bytes += bytes;
  ++s_parts;
  s_longest = microseconds > s_longest ? microseconds : s_longest;
  if (!last)
    return;
  if (s_longest >= 50000 && s_longest < 60000000)
    Write("the disc took %.0f ms for %u KB (%u parts)", s_longest / 1000.0, s_bytes / 1024,
          s_parts);
  s_bytes = s_parts = 0;
  s_longest = 0;
}

// The game was paused or loaded, so the next picture can't be compared with the last one.
inline void Restart()
{
  s_restart = true;
}

// Called by the video thread for each picture, with the time in the game.
inline void OnPicture(u64 ticks, u64 ticks_per_second)
{
  using Milliseconds = std::chrono::duration<double, std::milli>;
  constexpr double STUTTER = 20.0;
  static std::chrono::steady_clock::time_point s_last, s_missing_since, s_last_total;
  static u64 s_last_ticks = 0;
  static u32 s_missing_pictures = 0, s_missing_shaders = 0;
  static u32 s_stutters = 0, s_shaders = 0, s_written = 0;
  static double s_lost = 0;

  const auto now = std::chrono::steady_clock::now();
  const auto take = [](Cause cause) {
    Tally& tally = s_tallies[static_cast<size_t>(cause)];
    return std::pair{tally.microseconds.exchange(0) / 1000.0, tally.count.exchange(0)};
  };
  const auto [shader_time, shaders] = take(Cause::Shader);
  const auto [texture_time, textures] = take(Cause::Texture);
  const auto [disc_time, discs] = take(Cause::Disc);
  const u32 queued = s_queued.exchange(0);
  const u32 left_out = s_left_out.exchange(0);
  s_shaders += shaders + queued;

  if (!s_restart.exchange(false) && ticks > s_last_ticks)
  {
    const double real = Milliseconds(now - s_last).count();
    const double lost = real - 1000.0 * (ticks - s_last_ticks) / ticks_per_second;
    if (lost >= STUTTER)
    {
      ++s_stutters;
      s_lost += lost;
      Write("%.0f ms: shaders %.0f ms (%u), textures %.0f ms (%u), disc %.0f ms (%u), "
            "sent to background %u",
            lost, shader_time, shaders, texture_time, textures, disc_time, discs, queued);
    }
  }
  s_last = now;
  s_last_ticks = ticks;

  if (left_out != 0)
  {
    if (s_missing_pictures++ == 0)
      s_missing_since = now;
    s_missing_shaders += queued;
  }
  else if (s_missing_pictures != 0)
  {
    Write("background: %u shaders, something was missing for %.0f ms (%u pictures)",
          s_missing_shaders, Milliseconds(now - s_missing_since).count(), s_missing_pictures);
    s_missing_pictures = s_missing_shaders = 0;
  }

  if (now - s_last_total >= std::chrono::seconds(30))
  {
    s_last_total = now;
    if (s_written != s_stutters + s_shaders)
    {
      s_written = s_stutters + s_shaders;
      Write("so far: %u stutters, %.0f ms lost, %u new shaders", s_stutters, s_lost, s_shaders);
    }
  }
}
}  // namespace StutterLog
