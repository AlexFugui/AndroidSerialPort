#include "include/SerialPort.h"

#include <cerrno>
#include <fcntl.h>
#include <new>
#include <poll.h>
#include <sys/eventfd.h>
#include <termios.h>
#include <time.h>
#include <unistd.h>

static speed_t getBaudrate(int baudrate) {
    switch (baudrate) {
        case 0:
            return B0;
        case 50:
            return B50;
        case 75:
            return B75;
        case 110:
            return B110;
        case 134:
            return B134;
        case 150:
            return B150;
        case 200:
            return B200;
        case 300:
            return B300;
        case 600:
            return B600;
        case 1200:
            return B1200;
        case 1800:
            return B1800;
        case 2400:
            return B2400;
        case 4800:
            return B4800;
        case 9600:
            return B9600;
        case 19200:
            return B19200;
        case 38400:
            return B38400;
        case 57600:
            return B57600;
        case 115200:
            return B115200;
        case 230400:
            return B230400;
        case 460800:
            return B460800;
        case 500000:
            return B500000;
        case 576000:
            return B576000;
        case 921600:
            return B921600;
        case 1000000:
            return B1000000;
        case 1152000:
            return B1152000;
        case 1500000:
            return B1500000;
        case 2000000:
            return B2000000;
        case 2500000:
            return B2500000;
        case 3000000:
            return B3000000;
        case 3500000:
            return B3500000;
        case 4000000:
            return B4000000;
        default:
            return -1;
    }
}

static int64_t nowMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000;
}

SerialPort::~SerialPort() {
    if (fd >= 0) close(fd);
    if (wake >= 0) close(wake);
}

bool SerialPort::openPort(const char* path, int baud, int bits, int stops, int parity) {
    const auto speed = getBaudrate(baud);
    if (speed == static_cast<speed_t>(-1) || (bits != 7 && bits != 8)
            || (stops != 1 && stops != 2)) return false;
    tcflag_t flags = bits == 7 ? CS7 : CS8;
    if (stops == 2) flags |= CSTOPB;
    switch (parity) {
        case 'n': case 'N': case 's': case 'S': break;
        case 'e': case 'E': flags |= PARENB; break;
        case 'o': case 'O': flags |= PARENB | PARODD; break;
        default: return false;
    }

    wake = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (wake < 0) return false;
    fd = open(path, O_RDWR | O_NOCTTY | O_NONBLOCK | O_CLOEXEC);
    termios cfg{};
    if (fd < 0 || tcgetattr(fd, &cfg) != 0) return false;
    cfmakeraw(&cfg);
    cfg.c_cflag &= ~(CSIZE | PARENB | PARODD | CSTOPB);
    cfg.c_cflag |= flags | CREAD | CLOCAL;
    if (flags & PARENB) cfg.c_iflag |= INPCK;
    else cfg.c_iflag &= ~INPCK;
    cfg.c_cc[VMIN] = 1;
    cfg.c_cc[VTIME] = 0;
    return cfsetispeed(&cfg, speed) == 0 && cfsetospeed(&cfg, speed) == 0
            && tcsetattr(fd, TCSANOW, &cfg) == 0;
}

bool SerialPort::setMode(int mode) {
    if (mode == 0) return true;
    termios cfg{};
    if (tcgetattr(fd, &cfg) != 0) return false;
    if (mode == 1) {
        cfg.c_lflag &= ~(ICANON | ECHO | ECHOE | ISIG);
        cfg.c_oflag &= ~OPOST;
    } else if (mode == 2) {
        cfg.c_lflag |= ICANON | ECHO | ECHOE | ISIG;
        cfg.c_oflag |= OPOST;
    } else {
        return false;
    }
    return tcsetattr(fd, TCSANOW, &cfg) == 0;
}

void SerialPort::cancel() {
    // Leave the event readable so both pending readers and writers see cancellation.
    const uint64_t value = 1;
    while (write(wake, &value, sizeof(value)) < 0 && errno == EINTR) {}
}

int SerialPort::waitFor(short events, int64_t deadline) const {
    pollfd fds[] = {{fd, events, 0}, {wake, POLLIN, 0}};
    for (;;) {
        int timeout = -1;
        if (deadline >= 0) {
            const int64_t left = deadline - nowMs();
            if (left <= 0) return ETIMEDOUT;
            timeout = static_cast<int>(left);
        }
        const int result = poll(fds, 2, timeout);
        if (result < 0 && errno == EINTR) continue;
        if (result < 0) return errno;
        if (result == 0) return ETIMEDOUT;
        if (fds[1].revents) return ECANCELED;
        // Drain final incoming bytes even if the peer also hung up.
        if (events == POLLIN && (fds[0].revents & POLLIN)) return 0;
        if (fds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) return EIO;
        if (fds[0].revents & events) return 0;
    }
}

int SerialPort::readData(int capacity) {
    if (capacity <= 0 || capacity > 65536) return -EINVAL;
    if (capacity > bufferSize) {
        std::unique_ptr<uint8_t[]> next(new (std::nothrow) uint8_t[capacity]);
        if (!next) return -ENOMEM;
        buffer = std::move(next);
        bufferSize = capacity;
    }
    for (;;) {
        const int error = waitFor(POLLIN, -1);
        if (error) return -error;
        const int n = static_cast<int>(read(fd, buffer.get(), capacity));
        if (n > 0) return n;
        if (n == 0) return -EIO;
        if (errno != EAGAIN && errno != EINTR) return -errno;
    }
}

int SerialPort::writeData(const uint8_t* bytes, int length, int timeoutMs, int& written) {
    written = 0;
    const int64_t deadline = nowMs() + timeoutMs;
    while (written < length) {
        const int error = waitFor(POLLOUT, deadline);
        if (error) return error;
        const int n = static_cast<int>(write(fd, bytes + written, length - written));
        if (n > 0) written += n;
        else if (n == 0) return EIO;
        else if (errno != EAGAIN && errno != EINTR) return errno;
    }
    return 0;
}
