/***********************************************************************
 *	File: file.cpp
 *	Author: Andrey Kolesnikov
 *	Date: 13 oct 2006
 ***********************************************************************/

#if !defined(_WIN32)

#include <errno.h>
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include <sstream>

#include "../directory.h"
#include "../file.h"
#ifdef __ANDROID__
#include "android_fd_util.h"
#endif

namespace
{
int to_fd(void* impl) { return static_cast<int>(reinterpret_cast<std::intptr_t>(impl)); }
void* from_fd(int fd) { return reinterpret_cast<void*>(static_cast<std::intptr_t>(fd)); }

#ifndef O_LARGEFILE
#define O_LARGEFILE 0
#endif

int makeUnixOpenFlags(unsigned int oflag)
{
    int sysFlags = 0;
    if (oflag & File::ofRead)
        sysFlags = O_RDONLY;
    if (oflag & File::ofWrite)
    {
        if (oflag & File::ofRead)
            sysFlags = O_RDWR | O_TRUNC;
        else
            sysFlags = O_WRONLY | O_TRUNC;
        if (!(oflag & File::ofOpenExisting))
            sysFlags |= O_CREAT;
        if (oflag & File::ofNoTruncate)
        {
            sysFlags &= ~O_TRUNC;
        }
        if (oflag & File::ofAppend)
        {
            sysFlags |= O_APPEND;
            sysFlags &= ~O_TRUNC;
        }
    }
    if (oflag & File::ofCreateNew)
        sysFlags |= O_CREAT | O_EXCL;
#ifdef __ANDROID__
    sysFlags |= O_LARGEFILE;
#endif
    return sysFlags;
}

#ifdef __ANDROID__
int openAndroidDupFd(int rawFd, unsigned int oflag)
{
    if (rawFd < 0)
        return -1;
    int dupFd = ::dup(rawFd);
    if (dupFd == -1)
        return -1;
    if ((oflag & File::ofWrite) && !(oflag & File::ofNoTruncate) && !(oflag & File::ofAppend))
    {
        if (::ftruncate64(dupFd, 0) != 0)
        {
            // Some SAF providers may not support ftruncate on freshly created empty docs; ignore only if size is 0.
            struct stat64 st;
            if (::fstat64(dupFd, &st) == 0 && st.st_size > 0)
            {
                ::close(dupFd);
                return -1;
            }
        }
    }
    if (oflag & File::ofAppend)
        ::lseek64(dupFd, 0, SEEK_END);
    else
        ::lseek64(dupFd, 0, SEEK_SET);
    return dupFd;
}
#endif
}  // namespace

File::File() : m_impl(from_fd(-1)), m_pos(0) {}

File::File(const char* fName, unsigned int oflag, unsigned int systemDependentFlags) : m_name(fName), m_pos(0)
{
#ifdef __ANDROID__
    int androidFd = parseAndroidFdPath(fName);
    if (androidFd >= 0)
    {
        int dupFd = openAndroidDupFd(androidFd, oflag);
        if (dupFd == -1)
        {
            std::ostringstream ss;
            ss << "Error opening Android SAF descriptor " << fName << ": " << strerror(errno) << "(" << errno << ")";
            throw std::runtime_error(ss.str());
        }
        m_impl = from_fd(dupFd);
        return;
    }
#endif
    int sysFlags = makeUnixOpenFlags(oflag);
    auto fd = ::open(fName, sysFlags | systemDependentFlags, S_IRUSR | S_IWUSR | S_IRGRP | S_IWGRP);
    if (fd == -1)
    {
        std::ostringstream ss;
        ss << "Error opening file " << fName << ": " << strerror(errno) << "(" << errno << ")";
        throw std::runtime_error(ss.str());
    }
    m_impl = from_fd(fd);
}

File::~File()
{
    if (isOpen())
        close();
}

bool File::open(const char* fName, unsigned int oflag, unsigned int systemDependentFlags)
{
    m_name = fName;
    m_pos = 0;

    if (isOpen())
        close();

#ifdef __ANDROID__
    int androidFd = parseAndroidFdPath(fName);
    if (androidFd >= 0)
    {
        int dupFd = openAndroidDupFd(androidFd, oflag);
        m_impl = from_fd(dupFd);
        return dupFd != -1;
    }
#endif

    int sysFlags = makeUnixOpenFlags(oflag);
    createDir(extractFileDir(fName), true);
    auto fd = ::open(fName, sysFlags | systemDependentFlags, S_IRUSR | S_IWUSR | S_IRGRP | S_IWGRP);
    m_impl = from_fd(fd);
    return fd != -1;
}

bool File::close()
{
    if (::close(to_fd(m_impl)) == 0)
    {
        m_impl = from_fd(-1);
        return true;
    }

    return false;
}

int File::read(void* buffer, uint32_t count) const
{
    if (!isOpen())
        return -1;
#ifdef __ANDROID__
    if (parseAndroidFdPath(m_name) >= 0)
    {
        ssize_t n = ::pread64(to_fd(m_impl), buffer, count, static_cast<off64_t>(m_pos));
        if (n < 0 && errno == ESPIPE)
            n = ::read(to_fd(m_impl), buffer, count);
        if (n > 0)
            m_pos += static_cast<int64_t>(n);
        return static_cast<int>(n);
    }
#endif
    ssize_t n = ::read(to_fd(m_impl), buffer, count);
    if (n > 0)
        m_pos += static_cast<int64_t>(n);
    return static_cast<int>(n);
}

int File::write(const void* buffer, uint32_t count)
{
    if (!isOpen())
        return -1;
    uint32_t totalWritten = 0;
    const uint8_t* ptr = static_cast<const uint8_t*>(buffer);
    while (totalWritten < count)
    {
        ssize_t n = ::write(to_fd(m_impl), ptr + totalWritten, count - totalWritten);
        if (n < 0)
        {
            if (errno == EINTR)
                continue;
            return totalWritten > 0 ? static_cast<int>(totalWritten) : -1;
        }
        if (n == 0)
            break;
        totalWritten += static_cast<uint32_t>(n);
    }
    m_pos += static_cast<int64_t>(totalWritten);
    return static_cast<int>(totalWritten);
}

bool File::isOpen() const { return to_fd(m_impl) != -1; }

bool File::size(int64_t* const fileSize) const
{
    bool res = false;

#ifdef __ANDROID__
    struct stat64 buf;
    if (isOpen() && (fstat64(to_fd(m_impl), &buf) == 0))
    {
        *fileSize = static_cast<int64_t>(buf.st_size);
        res = true;
    }
#else
    struct stat buf;
    if (isOpen() && (fstat(to_fd(m_impl), &buf) == 0))
    {
        *fileSize = buf.st_size;
        res = true;
    }
#endif

    return res;
}

int64_t File::seek(const int64_t offset, const SeekMethod whence) const
{
    if (!isOpen())
        return UINT64_C(-1);

    int sWhence = 0;
    switch (whence)
    {
    case SeekMethod::smBegin:
        sWhence = SEEK_SET;
        break;
    case SeekMethod::smCurrent:
        sWhence = SEEK_CUR;
        break;
    case SeekMethod::smEnd:
        sWhence = SEEK_END;
        break;
    }
#ifdef __ANDROID__
    int64_t newPos = -1;
    if (sWhence == SEEK_CUR && parseAndroidFdPath(m_name) >= 0)
        newPos = static_cast<int64_t>(lseek64(to_fd(m_impl), m_pos + offset, SEEK_SET));
    else
        newPos = static_cast<int64_t>(lseek64(to_fd(m_impl), offset, sWhence));
#else
    int64_t newPos = static_cast<int64_t>(lseek(to_fd(m_impl), offset, sWhence));
#endif
    if (newPos >= 0)
        m_pos = newPos;
    return newPos;
}

bool File::truncate(const uint64_t newFileSize) const
{
#ifdef __ANDROID__
    return ftruncate64(to_fd(m_impl), static_cast<off64_t>(newFileSize)) == 0;
#else
    return ftruncate(to_fd(m_impl), newFileSize) == 0;
#endif
}

void File::sync() { ::sync(); }

#endif