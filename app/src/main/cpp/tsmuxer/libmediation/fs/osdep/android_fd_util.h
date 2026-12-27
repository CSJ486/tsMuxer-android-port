#ifndef ANDROID_FD_UTIL_H_
#define ANDROID_FD_UTIL_H_

#include <cctype>
#include <cstdlib>
#include <cstring>
#include <string>

/**
 * Parses virtual Android SAF file descriptor paths of the form:
 *   androidfd://<fd>/<display_filename.ext>
 *
 * Keeping the real filename (with extension) in the path allows upstream
 * tsMuxer routines (extractFileExt, extractFileName, isValidFileName) to
 * identify containers and validate filenames without copying multi-GB media.
 *
 * Returns the raw fd (>= 0) or -1 if the path is a normal POSIX filesystem path.
 */
inline int parseAndroidFdPath(const char* path)
{
    if (!path)
        return -1;
    static constexpr const char* PREFIX = "androidfd://";
    static constexpr size_t PREFIX_LEN = 12;
    if (std::strncmp(path, PREFIX, PREFIX_LEN) != 0)
        return -1;
    const char* numStart = path + PREFIX_LEN;
    if (!std::isdigit(static_cast<unsigned char>(*numStart)))
        return -1;
    char* endPtr = nullptr;
    long fd = std::strtol(numStart, &endPtr, 10);
    if (endPtr == numStart || fd < 0 || fd > 2147483647L)
        return -1;
    if (*endPtr != '\0' && *endPtr != '/')
        return -1;
    return static_cast<int>(fd);
}

inline int parseAndroidFdPath(const std::string& path) { return parseAndroidFdPath(path.c_str()); }

#endif  // ANDROID_FD_UTIL_H_
