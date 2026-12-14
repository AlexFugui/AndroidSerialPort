cmake_minimum_required(VERSION 3.22.1)
project(SerialPortLib LANGUAGES CXX)

add_library(SerialPortLib SHARED SerialPortJNI.cpp SerialPort.cpp)
target_compile_features(SerialPortLib PRIVATE cxx_std_14)
target_compile_options(SerialPortLib PRIVATE -Wall -Wextra -fvisibility=hidden)
# Keep API 19 support with NDK r25 and align LOAD segments for 4 KB and 16 KB devices.
target_link_options(SerialPortLib PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
