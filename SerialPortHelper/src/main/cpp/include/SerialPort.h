#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>

class SerialPort {
public:
    SerialPort() = default;
    ~SerialPort();
    SerialPort(const SerialPort&) = delete;
    SerialPort& operator=(const SerialPort&) = delete;

    bool openPort(const char* path, int baud, int bits, int stops, int parity);
    bool setMode(int mode);
    void cancel();
    int readData(int capacity);
    const uint8_t* data() const { return buffer.get(); }
    int writeData(const uint8_t* bytes, int length, int timeoutMs, int& written);

private:
    int waitFor(short events, int64_t deadline) const;
    int fd = -1;
    int wake = -1;
    std::unique_ptr<uint8_t[]> buffer;
    int bufferSize = 0;
};
