using System;
using System.Collections.Generic;
using StarControl.Core.Json;
using Xunit;

namespace StarControl.Core.Tests
{
    public class JsonTests
    {
        [Fact]
        public void ParsesScalars()
        {
            Assert.Equal(42L, Json.Json.Parse("42"));
            Assert.Equal(-7L, Json.Json.Parse("-7"));
            Assert.Equal(1.5, Json.Json.Parse("1.5"));
            Assert.Equal(true, Json.Json.Parse("true"));
            Assert.Equal(false, Json.Json.Parse("false"));
            Assert.Null(Json.Json.Parse("null"));
            Assert.Equal("hi", Json.Json.Parse("\"hi\""));
        }

        [Fact]
        public void ParsesNestedStructures()
        {
            var root = (Dictionary<string, object?>)Json.Json.Parse(
                "{\"a\":[1,2,{\"b\":\"c\"}],\"d\":{\"e\":null}}")!;
            var list = (List<object?>)root["a"]!;
            Assert.Equal(3, list.Count);
            Assert.Equal(1L, list[0]);
            var nested = (Dictionary<string, object?>)list[2]!;
            Assert.Equal("c", nested["b"]);
        }

        [Fact]
        public void HandlesStringEscapes()
        {
            Assert.Equal("a\"b\\c\nd\te", Json.Json.Parse("\"a\\\"b\\\\c\\nd\\te\""));
            Assert.Equal("\u4e2d", Json.Json.Parse("\"\\u4e2d\""));
        }

        [Fact]
        public void SerializesRoundTrip()
        {
            var text = "{\"id\":1,\"ok\":true,\"state\":{\"wanted\":3,\"name\":\"D:\\\\x\",\"list\":[1,2]}}";
            var again = Json.Json.Serialize(Json.Json.Parse(text));
            Assert.Equal(text, again);
        }

        [Theory]
        [InlineData("{")]
        [InlineData("{\"a\":}")]
        [InlineData("[1,]")]
        [InlineData("\"unterminated")]
        [InlineData("01")]
        [InlineData("{\"a\":1} trailing")]
        [InlineData("")]
        public void RejectsMalformedInput(string input)
        {
            Assert.Throws<JsonException>(() => Json.Json.Parse(input));
        }

        [Fact]
        public void RejectsDeeplyNestedInput()
        {
            var text = new string('[', 40) + new string(']', 40);
            Assert.Throws<JsonException>(() => Json.Json.Parse(text));
        }

        [Fact]
        public void SerializesControlCharacters()
        {
            var text = Json.Json.Serialize(new Dictionary<string, object?> { ["k"] = "a\u0001b" });
            Assert.Equal("{\"k\":\"a\\u0001b\"}", text);
        }
    }
}
