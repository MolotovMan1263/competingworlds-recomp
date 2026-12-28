// SPDX-License-Identifier: GPL-2.0-or-later

#pragma once

#include <cstdio>

#ifdef _WIN32
#include <io.h>
#else
#include <unistd.h>
#endif

#include "Common/IOFile.h"

namespace File
{
// Waits until everything written so far is on the disk itself, so that a power cut can't take it away again.
// False if any write to the file failed.
inline bool FlushToDisk(IOFile& file)
{
  if (!file.IsGood() || !file.Flush())
    return false;
#ifdef _WIN32
  return _commit(_fileno(file.GetHandle())) == 0;
#else
  return fsync(fileno(file.GetHandle())) == 0;
#endif
}
}  // namespace File
