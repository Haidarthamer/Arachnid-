// PROJECT ARACHNID - strict JSON reader/writer used for manifests and JNI results.
#pragma once

#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::json {

class Value;
using ValuePtr = std::shared_ptr<Value>;

class Value {
  public:
    enum class Type { kNull, kBool, kNumber, kString, kArray, kObject };

    Value() = default;

    static ValuePtr null();
    static ValuePtr boolean(bool value);
    static ValuePtr number(double value);
    static ValuePtr integer(int64_t value);
    static ValuePtr string(std::string value);
    static ValuePtr array();
    static ValuePtr object();

    [[nodiscard]] Type type() const { return type_; }
    [[nodiscard]] bool isNull() const { return type_ == Type::kNull; }
    [[nodiscard]] bool isBool() const { return type_ == Type::kBool; }
    [[nodiscard]] bool isNumber() const { return type_ == Type::kNumber; }
    [[nodiscard]] bool isString() const { return type_ == Type::kString; }
    [[nodiscard]] bool isArray() const { return type_ == Type::kArray; }
    [[nodiscard]] bool isObject() const { return type_ == Type::kObject; }

    [[nodiscard]] bool asBool() const { return bool_; }
    [[nodiscard]] double asNumber() const { return number_; }
    [[nodiscard]] const std::string& asString() const { return string_; }
    [[nodiscard]] const std::vector<ValuePtr>& asArray() const { return array_; }
    [[nodiscard]] const std::map<std::string, ValuePtr>& asObject() const { return object_; }

    // Object helpers. get() returns nullptr when the key is absent.
    [[nodiscard]] ValuePtr get(std::string_view key) const;
    [[nodiscard]] std::string stringOr(std::string_view key, std::string fallback = {}) const;
    [[nodiscard]] double numberOr(std::string_view key, double fallback = 0) const;
    [[nodiscard]] bool boolOr(std::string_view key, bool fallback = false) const;

    void set(std::string key, ValuePtr value);
    void push(ValuePtr value);

    [[nodiscard]] std::string dump(int indent = -1) const;

  private:
    Type type_ = Type::kNull;
    bool bool_ = false;
    double number_ = 0;
    std::string string_;
    std::vector<ValuePtr> array_;
    std::map<std::string, ValuePtr> object_;
};

// Parses a complete JSON document. Trailing garbage, duplicate keys, control
// characters in strings, and excessive nesting are rejected.
Expected<ValuePtr> parse(std::string_view text, int maxDepth = 64);
// Parses a document read from disk with a byte limit. Files larger than the
// limit are rejected without being parsed.
Expected<ValuePtr> parseFile(const std::string& path, size_t maxBytes = 8 * 1024 * 1024);

}  // namespace arachnid::json
