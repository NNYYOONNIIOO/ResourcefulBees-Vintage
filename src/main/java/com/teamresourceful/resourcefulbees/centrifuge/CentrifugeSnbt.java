package com.teamresourceful.resourcefulbees.centrifuge;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded 26.3 SNBT projection onto the 1.12 binary NBT types, for centrifuge outputs only. */
final class CentrifugeSnbt {
    // Allow the entire binary budget even if every one-byte string character was written as a \U escape.
    private static final int MAX_INPUT_CHARS = 64 * 1024;
    private static final Pattern UNICODE_NAME = Pattern.compile("[-a-zA-Z0-9 ]+");

    private final String input;
    private final int maxDepth;
    private int cursor;

    private CentrifugeSnbt(String input, int maxDepth) {
        this.input = input;
        this.maxDepth = maxDepth;
    }

    static NBTTagCompound readCompound(String input, int maxDepth) {
        if (input.length() > MAX_INPUT_CHARS) throw new IllegalArgumentException("SNBT exceeds " + MAX_INPUT_CHARS + " characters");
        CentrifugeSnbt parser = new CentrifugeSnbt(input, maxDepth);
        if (parser.peek() != '{') throw parser.invalid("expected a root compound");
        NBTTagCompound tag = parser.compound(0);
        parser.peek(); // trailing whitespace is allowed, trailing values are not
        if (parser.cursor != input.length()) throw parser.invalid("trailing data");
        return tag;
    }

    private NBTBase value(int depth) {
        checkDepth(depth);
        char ch = peek();
        switch (ch) {
            case '{': return compound(depth);
            case '[': return sequence(depth);
            case '\'':
            case '"': return new NBTTagString(quoted());
            default:
                if (digit(ch, 10) >= 0 || ch == '+' || ch == '-' || ch == '.') {
                    int start = cursor;
                    NBTBase real = floatingPoint();
                    if (real != null) return real;
                    cursor = start;
                    return integer(0);
                }
                String word = word();
                if (take('(')) return operation(word, depth);
                if ("true".equalsIgnoreCase(word)) return new NBTTagByte((byte) 1);
                if ("false".equalsIgnoreCase(word)) return new NBTTagByte((byte) 0);
                return new NBTTagString(word);
        }
    }

    private NBTTagCompound compound(int depth) {
        expect('{');
        NBTTagCompound tag = new NBTTagCompound();
        if (!take('}')) {
            do {
                char ch = peek();
                String key = ch == '\'' || ch == '"' ? quoted() : word();
                if (key.isEmpty()) throw invalid("empty compound key");
                expect(':');
                tag.setTag(key, value(depth + 1)); // like the donor, keep the last value for a repeated key
            } while (take(',') && peek() != '}');
            expect('}');
        }
        return tag;
    }

    private NBTBase sequence(int depth) {
        expect('[');
        char prefix = peek();
        int start = cursor;
        if (prefix == 'B' || prefix == 'I' || prefix == 'L') {
            cursor++;
            if (take(';')) return typedArray(width(prefix), depth);
            cursor = start;
        }
        NBTTagList result = new NBTTagList();
        if (take(']')) return result;
        List<NBTBase> entries = new ArrayList<>();
        do {
            entries.add(value(depth + 1));
        } while (take(',') && peek() != ']');
        expect(']');
        byte firstType = entries.get(0).getId();
        boolean compoundList = firstType == 10 || entries.stream().anyMatch(tag -> tag.getId() != firstType);
        for (NBTBase entry : entries) {
            // Modern binary NBT uses a compound with an empty key for non-compound elements of a mixed list.
            if (compoundList && !(entry instanceof NBTTagCompound)) {
                NBTTagCompound wrapped = new NBTTagCompound();
                wrapped.setTag("", entry);
                result.appendTag(wrapped);
            } else {
                // SNBT compound keys cannot be empty, so this cannot be mistaken for a wrapper.
                result.appendTag(entry);
            }
        }
        return result;
    }

    private NBTBase typedArray(int bits, int depth) {
        List<Long> values = new ArrayList<>();
        if (!take(']')) {
            checkDepth(depth + 1);
            do {
                values.add(integer(bits).getLong());
            } while (take(',') && peek() != ']');
            expect(']');
        }
        if (bits == 8) {
            byte[] bytes = new byte[values.size()];
            for (int i = 0; i < bytes.length; i++) bytes[i] = values.get(i).byteValue();
            return new NBTTagByteArray(bytes);
        }
        if (bits == 32) {
            int[] ints = new int[values.size()];
            for (int i = 0; i < ints.length; i++) ints[i] = values.get(i).intValue();
            return new NBTTagIntArray(ints);
        }
        return new NBTTagLongArray(values);
    }

    private NBTPrimitive integer(int arrayBits) {
        boolean negative = sign();
        int radix = 10;
        String digits;
        if (take('0')) {
            if (takeLetter('x')) {
                radix = 16;
                digits = digits(radix);
            } else {
                int afterZero = cursor;
                digits = takeLetter('b') ? digits(2) : "";
                if (digits.isEmpty()) {
                    cursor = afterZero; // 0b alone means the byte zero, not an incomplete binary token
                    if (digit(peek(), 10) >= 0 || peek() == '_') throw invalid("leading zero in integer");
                    digits = "0";
                } else {
                    radix = 2;
                }
            }
        } else {
            digits = digits(10);
        }
        if (digits.isEmpty()) throw invalid("expected integer digits");
        boolean unsigned = radix != 10;
        int suffixStart = cursor;
        char modifier = Character.toLowerCase(peek());
        int bits = 0;
        if (modifier == 's' || modifier == 'u') {
            cursor++;
            bits = width(peek());
            if (bits != 0) unsigned = modifier == 'u';
            else cursor = suffixStart;
        }
        if (bits == 0) bits = width(peek());
        if (bits != 0) cursor++;
        else bits = arrayBits == 0 ? 32 : arrayBits;
        if (arrayBits != 0 && bits > arrayBits) throw invalid("integer type is too wide for the array");
        if (negative && unsigned) throw invalid("negative unsigned integer");
        try {
            long n = unsigned ? Long.parseUnsignedLong(digits, radix) : Long.parseLong(negative ? "-" + digits : digits, radix);
            if (bits < Long.SIZE) {
                long signedLimit = 1L << (bits - 1);
                if (unsigned ? (n >>> bits) != 0 : n < -signedLimit || n >= signedLimit) {
                    throw invalid("integer outside its " + bits + "-bit range");
                }
            }
            switch (bits) {
                case 8: return new NBTTagByte((byte) n);
                case 16: return new NBTTagShort((short) n);
                case 32: return new NBTTagInt((int) n);
                default: return new NBTTagLong(n);
            }
        } catch (NumberFormatException ex) {
            throw invalid("integer outside its " + bits + "-bit range");
        }
    }

    @Nullable private NBTBase floatingPoint() {
        boolean negative = sign();
        String whole = digits(10);
        boolean dot = take('.');
        String fraction = dot ? digits(10) : "";
        if (whole.isEmpty() && fraction.isEmpty()) return null;
        boolean exponent = takeLetter('e');
        String power = "";
        if (exponent) {
            boolean minus = sign();
            String magnitude = digits(10);
            if (magnitude.isEmpty()) throw invalid("expected exponent digits");
            power = "e" + (minus ? "-" : "") + magnitude;
        }
        boolean single = takeLetter('f');
        if (!single && !takeLetter('d') && !dot && !exponent) return null;
        String number = (negative ? "-" : "") + whole + (dot ? "." + fraction : "") + power;
        if (single) {
            float f = Float.parseFloat(number);
            if (!Float.isFinite(f)) throw invalid("non-finite float");
            return new NBTTagFloat(f == 0 ? 0 : f);
        }
        double d = Double.parseDouble(number);
        if (!Double.isFinite(d)) throw invalid("non-finite double");
        return new NBTTagDouble(d == 0 ? 0 : d);
    }

    private NBTBase operation(String name, int depth) {
        if (!"bool".equals(name) && !"uuid".equals(name)) throw invalid("unknown operation " + name);
        NBTBase argument = value(depth + 1);
        take(','); // one optional trailing separator, not a second argument
        expect(')');
        if ("bool".equals(name) && argument instanceof NBTPrimitive) {
            return new NBTTagByte((byte) (((NBTPrimitive) argument).getDouble() == 0.0 ? 0 : 1));
        }
        if ("uuid".equals(name) && argument instanceof NBTTagString) return uuid(((NBTTagString) argument).getString());
        throw invalid("invalid argument to " + name);
    }

    private NBTTagIntArray uuid(String text) {
        // Java 8 UUID.fromString doesn't implement the modern length and segment-mask rules.
        if (text.length() > 36) throw invalid("invalid UUID");
        // These BMP decimal digits are recognized by the donor's JDK 25, but not by JDK 8 parseLong.
        StringBuilder normalized = new StringBuilder(text);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0de6' && c <= '\u0def') normalized.setCharAt(i, (char) ('0' + c - '\u0de6'));
            if (c >= '\ua9f0' && c <= '\ua9f9') normalized.setCharAt(i, (char) ('0' + c - '\ua9f0'));
        }
        String[] parts = normalized.toString().split("-", -1);
        if (parts.length != 5) throw invalid("invalid UUID");
        try {
            int upper = (int) Long.parseLong(parts[0], 16);
            int middle = ((int) Long.parseLong(parts[1], 16) << 16) | ((int) Long.parseLong(parts[2], 16) & 0xffff);
            long low = (Long.parseLong(parts[3], 16) << 48) | (Long.parseLong(parts[4], 16) & 0xffffffffffffL);
            return new NBTTagIntArray(new int[]{upper, middle, (int) (low >>> 32), (int) low});
        } catch (NumberFormatException ex) {
            throw invalid("invalid UUID");
        }
    }

    private String quoted() {
        char quote = input.charAt(cursor++);
        StringBuilder text = new StringBuilder();
        while (cursor < input.length()) {
            char ch = input.charAt(cursor++);
            if (ch == quote) return text.toString();
            if (ch != '\\') {
                text.append(ch);
                continue;
            }
            char escape = peek();
            if (cursor == input.length()) break;
            cursor++;
            switch (escape) {
                case '\\': case '"': case '\'': text.append(escape); break;
                case 's': text.append(' '); break;
                case 'b': text.append('\b'); break;
                case 't': text.append('\t'); break;
                case 'n': text.append('\n'); break;
                case 'f': text.append('\f'); break;
                case 'r': text.append('\r'); break;
                case 'x': text.appendCodePoint(hex(2)); break;
                case 'u': text.appendCodePoint(hex(4)); break;
                case 'U': text.appendCodePoint(hex(8)); break;
                case 'N': text.appendCodePoint(namedCodePoint()); break;
                default: throw invalid("unknown string escape");
            }
        }
        throw invalid("unterminated quoted string");
    }

    private int namedCodePoint() {
        expect('{');
        // The name matcher starts immediately after '{'; only the brace terminals skip whitespace.
        Matcher name = UNICODE_NAME.matcher(input).region(cursor, input.length());
        if (!name.lookingAt()) throw invalid("invalid Unicode character name");
        cursor = name.end();
        expect('}');
        int codePoint = CentrifugeUnicodeNames.codePoint(name.group());
        if (codePoint < 0) throw invalid("invalid Unicode character name");
        return codePoint;
    }

    private int hex(int count) {
        int codePoint = 0;
        for (int i = 0; i < count; i++) {
            int digit = cursor < input.length() ? digit(input.charAt(cursor), 16) : -1;
            if (digit < 0) throw invalid("expected " + count + " hexadecimal escape digits");
            cursor++;
            codePoint = (codePoint << 4) | digit;
        }
        if (!Character.isValidCodePoint(codePoint)) throw invalid("out-of-range Unicode escape");
        return codePoint;
    }

    private String word() {
        int start = cursor;
        while (cursor < input.length()) {
            char c = input.charAt(cursor);
            if (!(digit(c, 10) >= 0 || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c == '_' || c == '-' || c == '+' || c == '.')) break;
            cursor++;
        }
        if (cursor == start) throw invalid("expected an unquoted string");
        return input.substring(start, cursor);
    }

    private String digits(int radix) {
        peek();
        int start = cursor;
        while (cursor < input.length() && (digit(input.charAt(cursor), radix) >= 0 || input.charAt(cursor) == '_')) cursor++;
        if (start < cursor && (input.charAt(start) == '_' || input.charAt(cursor - 1) == '_')) {
            throw invalid("underscores must be inside a digit run");
        }
        return input.substring(start, cursor).replace("_", "");
    }

    private static int digit(char c, int radix) {
        if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F')) return -1;
        return Character.digit(c, radix);
    }

    private static int width(char suffix) {
        switch (suffix) {
            case 'b': case 'B': return 8;
            case 's': case 'S': return 16;
            case 'i': case 'I': return 32;
            case 'l': case 'L': return 64;
            default: return 0;
        }
    }

    private boolean sign() {
        if (take('-')) return true;
        take('+');
        return false;
    }

    private char peek() {
        // JDK 8 still classifies U+180E as whitespace; the donor's JDK 25 does not.
        while (cursor < input.length() && input.charAt(cursor) != '\u180e' && Character.isWhitespace(input.charAt(cursor))) cursor++;
        return cursor < input.length() ? input.charAt(cursor) : '\0';
    }

    private boolean takeLetter(char lower) {
        char ch = peek();
        if (ch != lower && ch != Character.toUpperCase(lower)) return false;
        cursor++;
        return true;
    }

    private boolean take(char expected) {
        if (peek() != expected) return false;
        cursor++;
        return true;
    }

    private void expect(char expected) {
        if (!take(expected)) throw invalid("expected '" + expected + "'");
    }

    private void checkDepth(int depth) {
        if (depth > maxDepth) throw invalid("data is nested more than " + maxDepth + " levels");
    }

    private IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("SNBT at character " + cursor + ": " + reason);
    }
}
