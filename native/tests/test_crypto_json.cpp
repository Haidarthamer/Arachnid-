#include <string>
#include <vector>

#include "arachnid/crypto/sha256.hpp"
#include "arachnid/json/json.hpp"
#include "test_framework.hpp"

using namespace arachnid;

namespace {

std::string hashOf(const std::string& text) {
    return crypto::sha256Hex(std::span<const uint8_t>(reinterpret_cast<const uint8_t*>(text.data()), text.size()));
}

}  // namespace

ARACHNID_TEST(sha256, known_vectors) {
    // FIPS 180-4 / NIST example vectors.
    CHECK_EQ(hashOf(""), std::string("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"));
    CHECK_EQ(hashOf("abc"), std::string("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
    CHECK_EQ(hashOf("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
             std::string("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"));
}

ARACHNID_TEST(sha256, incremental_matches_oneshot) {
    const std::string payload(1000, 'a');
    crypto::Sha256 hasher;
    for (size_t offset = 0; offset < payload.size(); offset += 7) {
        const size_t length = std::min<size_t>(7, payload.size() - offset);
        hasher.update(std::string_view(payload).substr(offset, length));
    }
    CHECK_EQ(crypto::toHex(hasher.finish()), hashOf(payload));
}

ARACHNID_TEST(sha256, million_a) {
    const std::string payload(1000000, 'a');
    CHECK_EQ(hashOf(payload), std::string("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"));
}

ARACHNID_TEST(json, parses_nested_document) {
    const char* document = R"({"name":"arachnid","version":2,"enabled":true,"items":[1,2,3],"nested":{"a":null}})";
    auto parsed = json::parse(document);
    CHECK_TRUE(parsed.hasValue());
    const auto& value = **parsed;
    CHECK_EQ(value.stringOr("name"), std::string("arachnid"));
    CHECK_EQ(value.numberOr("version"), 2.0);
    CHECK_TRUE(value.boolOr("enabled"));
    CHECK_EQ(value.get("items")->asArray().size(), size_t(3));
    CHECK_TRUE(value.get("nested")->get("a")->isNull());
}

ARACHNID_TEST(json, rejects_malformed_documents) {
    const std::vector<std::string> invalid = {
        "{", "{}x", "{\"a\":1,}", "[1,]", "\"unterminated", "{\"a\":1,\"a\":2}", "nul", "{\"a\":01}", "tru",
        "{\"a\":\"\\q\"}", "[\"\\ud800\"]",
    };
    for (const auto& document : invalid) {
        auto parsed = json::parse(document);
        CHECK_FALSE(parsed.hasValue());
    }
}

ARACHNID_TEST(json, rejects_excessive_nesting) {
    std::string deep;
    for (int i = 0; i < 200; ++i) deep.push_back('[');
    deep += "1";
    for (int i = 0; i < 200; ++i) deep.push_back(']');
    CHECK_FALSE(json::parse(deep).hasValue());
    CHECK_TRUE(json::parse(deep, 256).hasValue());
}

ARACHNID_TEST(json, round_trips_through_dump) {
    auto root = json::Value::object();
    root->set("text", json::Value::string("line\nbreak \"quoted\" \\ tab\t"));
    root->set("number", json::Value::number(3.5));
    auto array = json::Value::array();
    array->push(json::Value::integer(7));
    root->set("array", array);
    auto reparsed = json::parse(root->dump());
    CHECK_TRUE(reparsed.hasValue());
    CHECK_EQ((*reparsed)->stringOr("text"), std::string("line\nbreak \"quoted\" \\ tab\t"));
    CHECK_EQ((*reparsed)->numberOr("number"), 3.5);
    CHECK_EQ((*reparsed)->get("array")->asArray()[0]->asNumber(), 7.0);
}

ARACHNID_TEST(json, unicode_escapes_decode) {
    auto parsed = json::parse(R"({"s":"\u00e9\u20ac"})");
    CHECK_TRUE(parsed.hasValue());
    CHECK_EQ((*parsed)->stringOr("s"), std::string("\xc3\xa9\xe2\x82\xac"));
}
