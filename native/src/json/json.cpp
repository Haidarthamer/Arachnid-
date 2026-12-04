#include "arachnid/json/json.hpp"

#include <cmath>
#include <cstdlib>
#include <fstream>
#include <sstream>

namespace arachnid::json {
namespace {

constexpr size_t kMaxNodes = 200000;

class Parser {
  public:
    Parser(std::string_view text, int maxDepth) : text_(text), maxDepth_(maxDepth) {}

    Expected<ValuePtr> run() {
        skipWhitespace();
        ValuePtr root;
        auto parsed = parseValue(0);
        if (!parsed) return parsed;
        root = *parsed;
        skipWhitespace();
        if (pos_ != text_.size()) {
            return error("unexpected trailing content at offset " + std::to_string(pos_));
        }
        return root;
    }

  private:
    Error error(std::string detail) const {
        return Error{ErrorCode::kInvalidArgument, "JSON: " + std::move(detail)};
    }

    void skipWhitespace() {
        while (pos_ < text_.size()) {
            const char c = text_[pos_];
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                ++pos_;
            } else {
                break;
            }
        }
    }

    bool consume(char expected) {
        if (pos_ < text_.size() && text_[pos_] == expected) {
            ++pos_;
            return true;
        }
        return false;
    }

    Expected<ValuePtr> parseValue(int depth) {
        if (depth > maxDepth_) return error("maximum nesting depth exceeded");
        if (++nodes_ > kMaxNodes) return error("document exceeds node budget");
        if (pos_ >= text_.size()) return error("unexpected end of document");
        const char c = text_[pos_];
        switch (c) {
            case '{': return parseObject(depth);
            case '[': return parseArray(depth);
            case '"': {
                auto str = parseString();
                if (!str) return str.error();
                return Value::string(*str);
            }
            case 't':
                if (text_.compare(pos_, 4, "true") == 0) {
                    pos_ += 4;
                    return Value::boolean(true);
                }
                return error("invalid literal");
            case 'f':
                if (text_.compare(pos_, 5, "false") == 0) {
                    pos_ += 5;
                    return Value::boolean(false);
                }
                return error("invalid literal");
            case 'n':
                if (text_.compare(pos_, 4, "null") == 0) {
                    pos_ += 4;
                    return Value::null();
                }
                return error("invalid literal");
            default:
                if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
                return error(std::string("unexpected character '") + c + "'");
        }
    }

    Expected<ValuePtr> parseNumber() {
        const size_t start = pos_;
        if (pos_ < text_.size() && text_[pos_] == '-') ++pos_;
        if (pos_ < text_.size() && text_[pos_] == '0' && pos_ + 1 < text_.size() &&
            text_[pos_ + 1] >= '0' && text_[pos_ + 1] <= '9') {
            return error("leading zeros are not allowed in numbers");
        }
        size_t digits = 0;
        while (pos_ < text_.size() && text_[pos_] >= '0' && text_[pos_] <= '9') {
            ++pos_;
            ++digits;
        }
        if (digits == 0) return error("number requires at least one digit");
        if (pos_ < text_.size() && text_[pos_] == '.') {
            ++pos_;
            size_t frac = 0;
            while (pos_ < text_.size() && text_[pos_] >= '0' && text_[pos_] <= '9') {
                ++pos_;
                ++frac;
            }
            if (frac == 0) return error("fraction requires digits");
        }
        if (pos_ < text_.size() && (text_[pos_] == 'e' || text_[pos_] == 'E')) {
            ++pos_;
            if (pos_ < text_.size() && (text_[pos_] == '+' || text_[pos_] == '-')) ++pos_;
            size_t expDigits = 0;
            while (pos_ < text_.size() && text_[pos_] >= '0' && text_[pos_] <= '9') {
                ++pos_;
                ++expDigits;
            }
            if (expDigits == 0) return error("exponent requires digits");
        }
        const std::string token(text_.substr(start, pos_ - start));
        char* end = nullptr;
        const double value = std::strtod(token.c_str(), &end);
        if (end == nullptr || *end != '\0') return error("invalid number token");
        return Value::number(value);
    }

    static void appendUtf8(std::string& out, uint32_t codePoint) {
        if (codePoint <= 0x7F) {
            out.push_back(static_cast<char>(codePoint));
        } else if (codePoint <= 0x7FF) {
            out.push_back(static_cast<char>(0xC0 | (codePoint >> 6)));
            out.push_back(static_cast<char>(0x80 | (codePoint & 0x3F)));
        } else if (codePoint <= 0xFFFF) {
            out.push_back(static_cast<char>(0xE0 | (codePoint >> 12)));
            out.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (codePoint & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (codePoint >> 18)));
            out.push_back(static_cast<char>(0x80 | ((codePoint >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (codePoint & 0x3F)));
        }
    }

    Expected<std::string> parseString() {
        if (!consume('"')) return error("expected string");
        std::string out;
        while (true) {
            if (pos_ >= text_.size()) return error("unterminated string");
            const unsigned char c = static_cast<unsigned char>(text_[pos_]);
            if (c == '"') {
                ++pos_;
                return out;
            }
            if (c < 0x20) return error("raw control character in string");
            if (c != '\\') {
                out.push_back(static_cast<char>(c));
                ++pos_;
                continue;
            }
            ++pos_;
            if (pos_ >= text_.size()) return error("unterminated escape sequence");
            const char esc = text_[pos_++];
            switch (esc) {
                case '"': out.push_back('"'); break;
                case '\\': out.push_back('\\'); break;
                case '/': out.push_back('/'); break;
                case 'b': out.push_back('\b'); break;
                case 'f': out.push_back('\f'); break;
                case 'n': out.push_back('\n'); break;
                case 'r': out.push_back('\r'); break;
                case 't': out.push_back('\t'); break;
                case 'u': {
                    if (pos_ + 4 > text_.size()) return error("truncated \\u escape");
                    uint32_t code = 0;
                    for (int i = 0; i < 4; ++i) {
                        const char h = text_[pos_++];
                        code <<= 4;
                        if (h >= '0' && h <= '9') {
                            code |= static_cast<uint32_t>(h - '0');
                        } else if (h >= 'a' && h <= 'f') {
                            code |= static_cast<uint32_t>(h - 'a' + 10);
                        } else if (h >= 'A' && h <= 'F') {
                            code |= static_cast<uint32_t>(h - 'A' + 10);
                        } else {
                            return error("invalid hex digit in \\u escape");
                        }
                    }
                    if (code >= 0xD800 && code <= 0xDBFF) {
                        if (pos_ + 2 > text_.size() || text_[pos_] != '\\' || text_[pos_ + 1] != 'u') {
                            return error("unpaired high surrogate");
                        }
                        pos_ += 2;
                        if (pos_ + 4 > text_.size()) return error("truncated surrogate pair");
                        uint32_t low = 0;
                        for (int i = 0; i < 4; ++i) {
                            const char h = text_[pos_++];
                            low <<= 4;
                            if (h >= '0' && h <= '9') {
                                low |= static_cast<uint32_t>(h - '0');
                            } else if (h >= 'a' && h <= 'f') {
                                low |= static_cast<uint32_t>(h - 'a' + 10);
                            } else if (h >= 'A' && h <= 'F') {
                                low |= static_cast<uint32_t>(h - 'A' + 10);
                            } else {
                                return error("invalid hex digit in surrogate pair");
                            }
                        }
                        if (low < 0xDC00 || low > 0xDFFF) return error("invalid low surrogate");
                        code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
                    } else if (code >= 0xDC00 && code <= 0xDFFF) {
                        return error("unpaired low surrogate");
                    }
                    appendUtf8(out, code);
                    break;
                }
                default: return error("invalid escape character");
            }
        }
    }

    Expected<ValuePtr> parseArray(int depth) {
        consume('[');
        auto array = Value::array();
        skipWhitespace();
        if (consume(']')) return array;
        while (true) {
            skipWhitespace();
            auto element = parseValue(depth + 1);
            if (!element) return element;
            array->push(*element);
            skipWhitespace();
            if (consume(',')) continue;
            if (consume(']')) return array;
            return error("expected ',' or ']' in array");
        }
    }

    Expected<ValuePtr> parseObject(int depth) {
        consume('{');
        auto object = Value::object();
        skipWhitespace();
        if (consume('}')) return object;
        while (true) {
            skipWhitespace();
            if (pos_ >= text_.size() || text_[pos_] != '"') return error("expected object key string");
            auto key = parseString();
            if (!key) return key.error();
            if (object->asObject().count(*key) != 0) return error("duplicate object key '" + *key + "'");
            skipWhitespace();
            if (!consume(':')) return error("expected ':' after object key");
            skipWhitespace();
            auto value = parseValue(depth + 1);
            if (!value) return value;
            object->set(*key, *value);
            skipWhitespace();
            if (consume(',')) continue;
            if (consume('}')) return object;
            return error("expected ',' or '}' in object");
        }
    }

    std::string_view text_;
    size_t pos_ = 0;
    int maxDepth_;
    size_t nodes_ = 0;
};

void dumpTo(const Value& value, std::string& out, int indent, int level) {
    const bool pretty = indent >= 0;
    auto newline = [&](int depth) {
        if (!pretty) return;
        out.push_back('\n');
        out.append(static_cast<size_t>(depth * indent), ' ');
    };
    switch (value.type()) {
        case Value::Type::kNull: out += "null"; break;
        case Value::Type::kBool: out += value.asBool() ? "true" : "false"; break;
        case Value::Type::kNumber: {
            const double number = value.asNumber();
            if (!std::isfinite(number)) {
                out += "null";
            } else if (number == std::floor(number) && std::fabs(number) < 1e15) {
                out += std::to_string(static_cast<long long>(number));
            } else {
                std::ostringstream stream;
                stream.precision(17);
                stream << number;
                out += stream.str();
            }
            break;
        }
        case Value::Type::kString: {
            out.push_back('"');
            for (const char c : value.asString()) {
                switch (c) {
                    case '"': out += "\\\""; break;
                    case '\\': out += "\\\\"; break;
                    case '\n': out += "\\n"; break;
                    case '\r': out += "\\r"; break;
                    case '\t': out += "\\t"; break;
                    default:
                        if (static_cast<unsigned char>(c) < 0x20) {
                            static const char* kHex = "0123456789abcdef";
                            out += "\\u00";
                            out.push_back(kHex[(static_cast<unsigned char>(c) >> 4) & 0xF]);
                            out.push_back(kHex[static_cast<unsigned char>(c) & 0xF]);
                        } else {
                            out.push_back(c);
                        }
                }
            }
            out.push_back('"');
            break;
        }
        case Value::Type::kArray: {
            const auto& items = value.asArray();
            if (items.empty()) {
                out += "[]";
                break;
            }
            out.push_back('[');
            for (size_t i = 0; i < items.size(); ++i) {
                if (i != 0) out.push_back(',');
                newline(level + 1);
                dumpTo(*items[i], out, indent, level + 1);
            }
            newline(level);
            out.push_back(']');
            break;
        }
        case Value::Type::kObject: {
            const auto& members = value.asObject();
            if (members.empty()) {
                out += "{}";
                break;
            }
            out.push_back('{');
            bool first = true;
            for (const auto& [key, member] : members) {
                if (!first) out.push_back(',');
                first = false;
                newline(level + 1);
                dumpTo(*Value::string(key), out, indent, level + 1);
                out.push_back(':');
                if (pretty) out.push_back(' ');
                dumpTo(*member, out, indent, level + 1);
            }
            newline(level);
            out.push_back('}');
            break;
        }
    }
}

}  // namespace

ValuePtr Value::null() {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kNull;
    return value;
}

ValuePtr Value::boolean(bool flag) {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kBool;
    value->bool_ = flag;
    return value;
}

ValuePtr Value::number(double numberValue) {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kNumber;
    value->number_ = numberValue;
    return value;
}

ValuePtr Value::integer(int64_t numberValue) { return number(static_cast<double>(numberValue)); }

ValuePtr Value::string(std::string text) {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kString;
    value->string_ = std::move(text);
    return value;
}

ValuePtr Value::array() {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kArray;
    return value;
}

ValuePtr Value::object() {
    auto value = std::make_shared<Value>();
    value->type_ = Type::kObject;
    return value;
}

ValuePtr Value::get(std::string_view key) const {
    if (type_ != Type::kObject) return nullptr;
    const auto it = object_.find(std::string(key));
    return it == object_.end() ? nullptr : it->second;
}

std::string Value::stringOr(std::string_view key, std::string fallback) const {
    const auto member = get(key);
    if (!member || !member->isString()) return fallback;
    return member->asString();
}

double Value::numberOr(std::string_view key, double fallback) const {
    const auto member = get(key);
    if (!member || !member->isNumber()) return fallback;
    return member->asNumber();
}

bool Value::boolOr(std::string_view key, bool fallback) const {
    const auto member = get(key);
    if (!member || !member->isBool()) return fallback;
    return member->asBool();
}

void Value::set(std::string key, ValuePtr value) {
    object_[std::move(key)] = std::move(value);
}

void Value::push(ValuePtr value) { array_.push_back(std::move(value)); }

std::string Value::dump(int indent) const {
    std::string out;
    dumpTo(*this, out, indent, 0);
    return out;
}

Expected<ValuePtr> parse(std::string_view text, int maxDepth) {
    Parser parser(text, maxDepth);
    return parser.run();
}

Expected<ValuePtr> parseFile(const std::string& path, size_t maxBytes) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) return makeError(ErrorCode::kIoError, "cannot open " + path);
    stream.seekg(0, std::ios::end);
    const std::streamoff size = stream.tellg();
    if (size < 0) return makeError(ErrorCode::kIoError, "cannot determine size of " + path);
    if (static_cast<uint64_t>(size) > maxBytes) {
        return makeError(ErrorCode::kLimitExceeded, "JSON document exceeds byte limit: " + path);
    }
    stream.seekg(0, std::ios::beg);
    std::string content(static_cast<size_t>(size), '\0');
    if (size > 0) stream.read(content.data(), size);
    if (!stream && !stream.eof()) return makeError(ErrorCode::kIoError, "cannot read " + path);
    return parse(content);
}

}  // namespace arachnid::json
