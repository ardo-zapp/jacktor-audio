#pragma once
#include <mutex>

inline std::recursive_mutex analyzerMutex;
inline std::recursive_mutex gaiaMutex;
using StatusGuard = std::lock_guard<std::recursive_mutex>;
