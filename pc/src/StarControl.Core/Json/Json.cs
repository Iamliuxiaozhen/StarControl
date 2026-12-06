using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.Text;

namespace StarControl.Core.Json
{
    /// <summary>
    /// Small dependency-free JSON reader/writer.
    /// The PC side targets .NET Framework 4.8 (ScriptHookVDotNet), so pulling in a
    /// JSON library would drag extra DLLs into the GTA V scripts folder.
    /// </summary>
    public static class Json
    {
        private const int MaxDepth = 32;

        public static object? Parse(string text)
        {
            if (text == null) throw new JsonException("input is null");
            var reader = new Reader(text);
            reader.SkipWhitespace();
            var value = reader.ReadValue(0);
            reader.SkipWhitespace();
            if (!reader.AtEnd)
                throw new JsonException("trailing characters at position " + reader.Position);
            return value;
        }

        public static string Serialize(object? value)
        {
            var sb = new StringBuilder();
            WriteValue(sb, value);
            return sb.ToString();
        }

        private static void WriteValue(StringBuilder sb, object? value)
        {
            switch (value)
            {
                case null:
                    sb.Append("null");
                    return;
                case string s:
                    WriteString(sb, s);
                    return;
                case bool b:
                    sb.Append(b ? "true" : "false");
                    return;
                case int i:
                    sb.Append(i.ToString(CultureInfo.InvariantCulture));
                    return;
                case long l:
                    sb.Append(l.ToString(CultureInfo.InvariantCulture));
                    return;
                case double d:
                    sb.Append(FormatDouble(d));
                    return;
                case float f:
                    sb.Append(FormatDouble(f));
                    return;
                case IDictionary<string, object?> map:
                    WriteObject(sb, map);
                    return;
                case IEnumerable list:
                    WriteArray(sb, list);
                    return;
                default:
                    throw new JsonException("cannot serialize type " + value.GetType().FullName);
            }
        }

        private static string FormatDouble(double d)
        {
            if (double.IsNaN(d) || double.IsInfinity(d))
                throw new JsonException("cannot serialize non-finite number");
            return d.ToString("R", CultureInfo.InvariantCulture);
        }

        private static void WriteObject(StringBuilder sb, IDictionary<string, object?> map)
        {
            sb.Append('{');
            var first = true;
            foreach (var pair in map)
            {
                if (!first) sb.Append(',');
                first = false;
                WriteString(sb, pair.Key);
                sb.Append(':');
                WriteValue(sb, pair.Value);
            }
            sb.Append('}');
        }

        private static void WriteArray(StringBuilder sb, IEnumerable items)
        {
            sb.Append('[');
            var first = true;
            foreach (var item in items)
            {
                if (!first) sb.Append(',');
                first = false;
                WriteValue(sb, item);
            }
            sb.Append(']');
        }

        private static void WriteString(StringBuilder sb, string s)
        {
            sb.Append('"');
            foreach (var c in s)
            {
                switch (c)
                {
                    case '"': sb.Append("\\\""); break;
                    case '\\': sb.Append("\\\\"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    case '\b': sb.Append("\\b"); break;
                    case '\f': sb.Append("\\f"); break;
                    default:
                        if (c < 0x20)
                            sb.Append("\\u").Append(((int)c).ToString("x4", CultureInfo.InvariantCulture));
                        else
                            sb.Append(c);
                        break;
                }
            }
            sb.Append('"');
        }

        private sealed class Reader
        {
            private readonly string _text;
            private int _pos;

            public Reader(string text)
            {
                _text = text;
            }

            public int Position => _pos;

            public bool AtEnd => _pos >= _text.Length;

            public void SkipWhitespace()
            {
                while (_pos < _text.Length)
                {
                    var c = _text[_pos];
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r') _pos++;
                    else break;
                }
            }

            public object? ReadValue(int depth)
            {
                if (depth > MaxDepth) throw new JsonException("nesting too deep");
                if (AtEnd) throw new JsonException("unexpected end of input");

                var c = _text[_pos];
                switch (c)
                {
                    case '{': return ReadObject(depth);
                    case '[': return ReadArray(depth);
                    case '"': return ReadString();
                    case 't': Expect("true"); return true;
                    case 'f': Expect("false"); return false;
                    case 'n': Expect("null"); return null;
                    default:
                        if (c == '-' || (c >= '0' && c <= '9')) return ReadNumber();
                        throw new JsonException("unexpected character '" + c + "' at position " + _pos);
                }
            }

            private void Expect(string literal)
            {
                if (_pos + literal.Length > _text.Length ||
                    string.CompareOrdinal(_text, _pos, literal, 0, literal.Length) != 0)
                    throw new JsonException("invalid literal at position " + _pos);
                _pos += literal.Length;
            }

            private Dictionary<string, object?> ReadObject(int depth)
            {
                var map = new Dictionary<string, object?>(StringComparer.Ordinal);
                _pos++; // {
                SkipWhitespace();
                if (!AtEnd && _text[_pos] == '}') { _pos++; return map; }

                while (true)
                {
                    SkipWhitespace();
                    if (AtEnd || _text[_pos] != '"')
                        throw new JsonException("expected object key at position " + _pos);
                    var key = ReadString();
                    SkipWhitespace();
                    if (AtEnd || _text[_pos] != ':')
                        throw new JsonException("expected ':' at position " + _pos);
                    _pos++;
                    SkipWhitespace();
                    map[key] = ReadValue(depth + 1);
                    SkipWhitespace();
                    if (AtEnd) throw new JsonException("unterminated object");
                    if (_text[_pos] == ',') { _pos++; continue; }
                    if (_text[_pos] == '}') { _pos++; return map; }
                    throw new JsonException("expected ',' or '}' at position " + _pos);
                }
            }

            private List<object?> ReadArray(int depth)
            {
                var list = new List<object?>();
                _pos++; // [
                SkipWhitespace();
                if (!AtEnd && _text[_pos] == ']') { _pos++; return list; }

                while (true)
                {
                    SkipWhitespace();
                    list.Add(ReadValue(depth + 1));
                    SkipWhitespace();
                    if (AtEnd) throw new JsonException("unterminated array");
                    if (_text[_pos] == ',') { _pos++; continue; }
                    if (_text[_pos] == ']') { _pos++; return list; }
                    throw new JsonException("expected ',' or ']' at position " + _pos);
                }
            }

            private string ReadString()
            {
                _pos++; // opening quote
                var sb = new StringBuilder();
                while (true)
                {
                    if (AtEnd) throw new JsonException("unterminated string");
                    var c = _text[_pos++];
                    if (c == '"') return sb.ToString();
                    if (c == '\\')
                    {
                        if (AtEnd) throw new JsonException("unterminated escape");
                        var esc = _text[_pos++];
                        switch (esc)
                        {
                            case '"': sb.Append('"'); break;
                            case '\\': sb.Append('\\'); break;
                            case '/': sb.Append('/'); break;
                            case 'n': sb.Append('\n'); break;
                            case 'r': sb.Append('\r'); break;
                            case 't': sb.Append('\t'); break;
                            case 'b': sb.Append('\b'); break;
                            case 'f': sb.Append('\f'); break;
                            case 'u':
                                if (_pos + 4 > _text.Length) throw new JsonException("bad unicode escape");
                                sb.Append((char)int.Parse(_text.Substring(_pos, 4), NumberStyles.HexNumber, CultureInfo.InvariantCulture));
                                _pos += 4;
                                break;
                            default:
                                throw new JsonException("bad escape '\\" + esc + "'");
                        }
                        continue;
                    }
                    if (c < 0x20) throw new JsonException("control character in string");
                    sb.Append(c);
                }
            }

            private object ReadNumber()
            {
                var start = _pos;
                if (_text[_pos] == '-') _pos++;

                var digitStart = _pos;
                while (_pos < _text.Length && char.IsDigit(_text[_pos])) _pos++;
                if (_pos == digitStart) throw new JsonException("invalid number at position " + start);

                // JSON forbids leading zeros ("01"), which long.Parse would happily accept.
                if (_text[digitStart] == '0' && _pos - digitStart > 1)
                    throw new JsonException("numbers must not have leading zeros");
                var isInteger = true;
                if (_pos < _text.Length && _text[_pos] == '.')
                {
                    isInteger = false;
                    _pos++;
                    while (_pos < _text.Length && char.IsDigit(_text[_pos])) _pos++;
                }
                if (_pos < _text.Length && (_text[_pos] == 'e' || _text[_pos] == 'E'))
                {
                    isInteger = false;
                    _pos++;
                    if (_pos < _text.Length && (_text[_pos] == '+' || _text[_pos] == '-')) _pos++;
                    while (_pos < _text.Length && char.IsDigit(_text[_pos])) _pos++;
                }

                var token = _text.Substring(start, _pos - start);
                if (token.Length == 0 || token == "-") throw new JsonException("invalid number");

                if (isInteger && long.TryParse(token, NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out var l))
                    return l;
                if (double.TryParse(token, NumberStyles.Float, CultureInfo.InvariantCulture, out var d))
                    return d;
                throw new JsonException("invalid number '" + token + "'");
            }
        }
    }

    /// <summary>Thrown for every malformed JSON payload.</summary>
    public sealed class JsonException : Exception
    {
        public JsonException(string message) : base(message)
        {
        }
    }
}
