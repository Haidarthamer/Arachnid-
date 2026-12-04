#include <algorithm>

#include "test_framework.hpp"

namespace arachnid::test {

std::vector<TestCase>& registry() {
    static std::vector<TestCase> cases;
    return cases;
}

int runAll(const std::string& filter) {
    int passed = 0;
    int failed = 0;
    for (const auto& testCase : registry()) {
        const std::string fullName = testCase.suite + "." + testCase.name;
        if (!filter.empty() && fullName.find(filter) == std::string::npos) continue;
        try {
            testCase.body();
            std::cout << "[  PASS  ] " << fullName << "\n";
            ++passed;
        } catch (const Failure& failure) {
            std::cout << "[  FAIL  ] " << fullName << "\n           " << failure.message << "\n";
            ++failed;
        } catch (const std::exception& exception) {
            std::cout << "[  FAIL  ] " << fullName << "\n           unexpected exception: " << exception.what()
                      << "\n";
            ++failed;
        } catch (...) {
            std::cout << "[  FAIL  ] " << fullName << "\n           unexpected non-standard exception\n";
            ++failed;
        }
    }
    std::cout << "\n" << passed << " passed, " << failed << " failed, " << (passed + failed) << " total\n";
    return failed == 0 ? 0 : 1;
}

}  // namespace arachnid::test

int main(int argc, char** argv) {
    const std::string filter = argc > 1 ? argv[1] : "";
    return arachnid::test::runAll(filter);
}
