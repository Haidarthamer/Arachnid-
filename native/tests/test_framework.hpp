// PROJECT ARACHNID - minimal self-contained test harness (no external deps).
#pragma once

#include <functional>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

namespace arachnid::test {

struct TestCase {
    std::string suite;
    std::string name;
    std::function<void()> body;
};

std::vector<TestCase>& registry();
int runAll(const std::string& filter);

struct Registrar {
    Registrar(const char* suite, const char* name, std::function<void()> body) {
        registry().push_back({suite, name, std::move(body)});
    }
};

struct Failure {
    std::string message;
};

inline void fail(const std::string& file, int line, const std::string& expression, const std::string& detail) {
    std::ostringstream stream;
    stream << file << ":" << line << ": CHECK(" << expression << ") failed";
    if (!detail.empty()) stream << " -- " << detail;
    throw Failure{stream.str()};
}

}  // namespace arachnid::test

#define ARACHNID_TEST(suiteName, testName)                                                     \
    static void suiteName##_##testName##_body();                                               \
    static ::arachnid::test::Registrar suiteName##_##testName##_registrar(#suiteName, #testName, \
                                                                        &suiteName##_##testName##_body); \
    static void suiteName##_##testName##_body()

#define CHECK(condition)                                                                    \
    do {                                                                                    \
        if (!(condition)) ::arachnid::test::fail(__FILE__, __LINE__, #condition, "");        \
    } while (false)

#define CHECK_EQ(actual, expected)                                                                    \
    do {                                                                                              \
        const auto actualValue = (actual);                                                            \
        const auto expectedValue = (expected);                                                        \
        if (!(actualValue == expectedValue)) {                                                        \
            std::ostringstream detailStream;                                                          \
            detailStream << "actual=" << actualValue << " expected=" << expectedValue;                \
            ::arachnid::test::fail(__FILE__, __LINE__, #actual " == " #expected, detailStream.str()); \
        }                                                                                             \
    } while (false)

#define CHECK_TRUE(condition) CHECK(condition)
#define CHECK_FALSE(condition) CHECK(!(condition))
