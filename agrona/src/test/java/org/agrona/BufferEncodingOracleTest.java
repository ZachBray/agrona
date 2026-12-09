/*
 * Copyright 2014-2025 Real Logic Limited.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.agrona;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.agrona.concurrent.UnsafeBuffer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Property based tests of the ASCII and UTF-8 encoding methods of the buffer implementations, using the JDK's number
 * formatting, parsing and charset encoding as test oracles.
 */
class BufferEncodingOracleTest
{
    static final int OFFSET = 3;

    @Provide
    Arbitrary<Integer> bufferTypes()
    {
        return Arbitraries.integers().between(0, 3);
    }

    static MutableDirectBuffer newBuffer(final int type)
    {
        switch (type)
        {
            case 0:
                return new UnsafeBuffer(new byte[128]);
            case 1:
                return new UnsafeBuffer(ByteBuffer.allocateDirect(128));
            case 2:
                return new ExpandableArrayBuffer(8);
            default:
                return new ExpandableDirectByteBuffer(8);
        }
    }

    // Strings which are mostly, but not always, valid numbers.
    @Provide
    Arbitrary<String> numberLike()
    {
        final Arbitrary<String> digits = Arbitraries.strings().withChars("0123456789").ofMinLength(1).ofMaxLength(21);
        final Arbitrary<String> noise = Arbitraries.strings()
            .withChars("0123456789-+ a/:").ofMinLength(0).ofMaxLength(21);
        final Arbitrary<String> edges = Arbitraries.of(
            "2147483647", "2147483648", "-2147483648", "-2147483649", "9223372036854775807", "9223372036854775808",
            "-9223372036854775808", "-9223372036854775809", "-", "0", "-0", "00000000000000000000001", "-000",
            "4294967296", "-4294967296", "18446744073709551616", "99999999999999999999");
        return Arbitraries.frequencyOf(
            net.jqwik.api.Tuple.of(4, digits),
            net.jqwik.api.Tuple.of(3, digits.map(s -> "-" + s)),
            net.jqwik.api.Tuple.of(2, noise),
            net.jqwik.api.Tuple.of(2, edges));
    }

    static Object outcome(final Supplier<Object> supplier)
    {
        try
        {
            return supplier.get();
        }
        catch (final NumberFormatException ex)
        {
            return "NumberFormatException";
        }
    }

    static boolean isNatural(final String s)
    {
        return !s.isEmpty() && s.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    @Property(tries = 5000)
    void parseIntAscii(@ForAll("bufferTypes") final int type, @ForAll("numberLike") final String s)
    {
        // The JDK accepts a leading '+' sign which is not part of the ASCII format
        final boolean comparable = !s.startsWith("+");
        final MutableDirectBuffer buffer = newBuffer(type);
        buffer.putStringWithoutLengthAscii(OFFSET, s);

        if (comparable)
        {
            final Object expected = outcome(() -> Integer.parseInt(s));
            assertEquals(expected, outcome(() -> buffer.parseIntAscii(OFFSET, s.length())), "buffer " + s);
            assertEquals(expected, outcome(() -> AsciiEncoding.parseIntAscii(s, 0, s.length())), "cs " + s);
            assertEquals(expected, outcome(() -> AsciiEncoding.parseIntAscii("x" + s + "y", 1, s.length())), "cs " + s);

            final Object expectedLong = outcome(() -> Long.parseLong(s));
            assertEquals(expectedLong, outcome(() -> buffer.parseLongAscii(OFFSET, s.length())), "buffer long " + s);
            assertEquals(expectedLong, outcome(() -> AsciiEncoding.parseLongAscii(s, 0, s.length())), "cs long " + s);
        }

        final Object expectedNatural = isNatural(s) ? outcome(() -> Integer.parseInt(s)) : "NumberFormatException";
        assertEquals(
            expectedNatural, outcome(() -> buffer.parseNaturalIntAscii(OFFSET, s.length())), "natural int " + s);
        final Object expectedNaturalLong = isNatural(s) ? outcome(() -> Long.parseLong(s)) : "NumberFormatException";
        assertEquals(
            expectedNaturalLong, outcome(() -> buffer.parseNaturalLongAscii(OFFSET, s.length())), "natural long " + s);
    }

    @Property(tries = 5000)
    void putIntAndLongAscii(
        @ForAll("bufferTypes") final int type, @ForAll final int intValue, @ForAll final long longValue)
    {
        final MutableDirectBuffer buffer = newBuffer(type);

        final String intString = Integer.toString(intValue);
        assertEquals(intString.length(), buffer.putIntAscii(OFFSET, intValue));
        assertEquals(intString, buffer.getStringWithoutLengthAscii(OFFSET, intString.length()));
        assertEquals(intValue, buffer.parseIntAscii(OFFSET, intString.length()));

        final String longString = Long.toString(longValue);
        assertEquals(longString.length(), buffer.putLongAscii(OFFSET, longValue));
        assertEquals(longString, buffer.getStringWithoutLengthAscii(OFFSET, longString.length()));
        assertEquals(longValue, buffer.parseLongAscii(OFFSET, longString.length()));

        final int natural = intValue & Integer.MAX_VALUE;
        final String naturalString = Integer.toString(natural);
        assertEquals(naturalString.length(), buffer.putNaturalIntAscii(OFFSET, natural));
        assertEquals(naturalString, buffer.getStringWithoutLengthAscii(OFFSET, naturalString.length()));

        final long naturalLong = longValue & Long.MAX_VALUE;
        final String naturalLongString = Long.toString(naturalLong);
        assertEquals(naturalLongString.length(), buffer.putNaturalLongAscii(OFFSET, naturalLong));
        assertEquals(naturalLongString, buffer.getStringWithoutLengthAscii(OFFSET, naturalLongString.length()));

        final int end = 40;
        final int start = buffer.putNaturalIntAsciiFromEnd(natural, end);
        assertEquals(naturalString, buffer.getStringWithoutLengthAscii(start, end - start));
    }

    @Property(tries = 5000)
    void putNaturalPaddedIntAscii(
        @ForAll("bufferTypes") final int type,
        @ForAll @IntRange(min = 1, max = 12) final int length,
        @ForAll("naturals") final int value)
    {
        final MutableDirectBuffer buffer = newBuffer(type);
        final String expected = String.format("%0" + length + "d", value);

        if (expected.length() > length)
        {
            assertThrows(NumberFormatException.class, () -> buffer.putNaturalPaddedIntAscii(OFFSET, length, value));
        }
        else
        {
            buffer.putNaturalPaddedIntAscii(OFFSET, length, value);
            assertEquals(expected, buffer.getStringWithoutLengthAscii(OFFSET, length));
            assertEquals(value, buffer.parseNaturalIntAscii(OFFSET, length));
            assertEquals(value, buffer.parseIntAscii(OFFSET, length));
        }
    }

    @Provide
    Arbitrary<Integer> naturals()
    {
        return Arbitraries.oneOf(
            Arbitraries.integers().between(0, 1000),
            Arbitraries.integers().between(0, Integer.MAX_VALUE),
            Arbitraries.of(0, 9, 10, 99, 100, 999_999_999, 1_000_000_000, Integer.MAX_VALUE));
    }

    @Property(tries = 5000)
    void stringRoundTrips(@ForAll("bufferTypes") final int type, @ForAll("strings") final String value)
    {
        final MutableDirectBuffer buffer = newBuffer(type);
        final byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        // One byte per char with non-ASCII chars, including each half of a surrogate pair, replaced by '?'
        final byte[] ascii = new byte[value.length()];
        for (int i = 0; i < ascii.length; i++)
        {
            final char c = value.charAt(i);
            ascii[i] = c > 127 ? (byte)'?' : (byte)c;
        }

        assertEquals(4 + utf8.length, buffer.putStringUtf8(OFFSET, value), "putStringUtf8 length");
        assertEquals(utf8.length, buffer.getInt(OFFSET), "utf8 length prefix");
        assertEquals(new String(utf8, StandardCharsets.UTF_8), buffer.getStringUtf8(OFFSET), "getStringUtf8");
        final byte[] written = new byte[utf8.length];
        buffer.getBytes(OFFSET + 4, written);
        assertEquals(new String(utf8, StandardCharsets.ISO_8859_1), new String(written, StandardCharsets.ISO_8859_1));

        assertEquals(utf8.length, buffer.putStringWithoutLengthUtf8(OFFSET, value), "putStringWithoutLengthUtf8");
        assertEquals(
            new String(utf8, StandardCharsets.UTF_8),
            buffer.getStringWithoutLengthUtf8(OFFSET, utf8.length),
            "getStringWithoutLengthUtf8");

        assertEquals(4 + ascii.length, buffer.putStringAscii(OFFSET, value), "putStringAscii");
        assertEquals(new String(ascii, StandardCharsets.US_ASCII), buffer.getStringAscii(OFFSET), "getStringAscii");
        assertEquals(
            ascii.length, buffer.putStringAscii(OFFSET, (CharSequence)new StringBuilder(value)) - 4,
            "putStringAscii(CharSequence)");
        assertEquals(new String(ascii, StandardCharsets.US_ASCII), buffer.getStringAscii(OFFSET), "CharSequence");

        assertEquals(ascii.length, buffer.putStringWithoutLengthAscii(OFFSET, value), "putStringWithoutLengthAscii");
        assertEquals(
            new String(ascii, StandardCharsets.US_ASCII),
            buffer.getStringWithoutLengthAscii(OFFSET, ascii.length),
            "getStringWithoutLengthAscii");

        final StringBuilder appendable = new StringBuilder();
        buffer.putStringAscii(OFFSET, value);
        assertEquals(ascii.length, buffer.getStringAscii(OFFSET, appendable), "getStringAscii(Appendable)");
        assertEquals(new String(ascii, StandardCharsets.US_ASCII), appendable.toString());
    }

    @Provide
    Arbitrary<String> strings()
    {
        return Arbitraries.oneOf(
            Arbitraries.strings().ofMaxLength(20),
            Arbitraries.strings().ascii().ofMaxLength(20),
            Arbitraries.strings().withCharRange('\u0000', 'ÿ').ofMaxLength(20),
            Arbitraries.strings().withCharRange('ퟰ', '').ofMaxLength(10));
    }
}
