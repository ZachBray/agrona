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
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.agrona.concurrent.UnsafeBuffer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based test of {@link ExpandableRingBuffer} against a queue of messages as a test oracle.
 */
class ExpandableRingBufferOracleTest
{
    record Step(int code, int a, int b)
    {
    }

    @Provide
    Arbitrary<List<Step>> steps()
    {
        final Arbitrary<Integer> small = Arbitraries.integers().between(0, 127);
        return Combinators.combine(Arbitraries.integers().between(0, 9), small, small)
            .as(Step::new)
            .list().ofMinSize(1).ofMaxSize(150);
    }

    static int alignedLength(final int length)
    {
        return BitUtil.align(ExpandableRingBuffer.HEADER_LENGTH + length, ExpandableRingBuffer.HEADER_ALIGNMENT);
    }

    @Property(tries = 2000)
    @SuppressWarnings("MethodLength")
    void ringBuffer(
        @ForAll("initialCapacities") final int initialCapacity,
        @ForAll("maxCapacities") final int maxCapacity,
        @ForAll final boolean isDirect,
        @ForAll("steps") final List<Step> steps)
    {
        final ExpandableRingBuffer ring = new ExpandableRingBuffer(
            Math.min(initialCapacity, maxCapacity), maxCapacity, isDirect);
        final ArrayDeque<byte[]> model = new ArrayDeque<>();
        final List<String> history = new ArrayList<>();
        final UnsafeBuffer src = new UnsafeBuffer(new byte[256]);
        int counter = 0;

        for (int i = 0; i < steps.size(); i++)
        {
            final Step step = steps.get(i);
            final String context = "step " + i + " " + step + " " + history;

            switch (step.code())
            {
                case 0:
                case 1:
                case 2:
                case 3:
                {
                    final int length = step.a() % 70;
                    final byte[] message = new byte[length];
                    for (int j = 0; j < length; j++)
                    {
                        message[j] = (byte)(counter + j);
                    }
                    counter++;
                    final int offset = step.b() % 8;
                    src.putBytes(offset, message);
                    final int capacityBefore = ring.capacity();
                    final boolean appended = ring.append(src, offset, length);
                    history.add("append(" + length + ")=" + appended + " head=" + ring.head() + " tail=" +
                        ring.tail() + " capacity=" + ring.capacity());
                    if (appended)
                    {
                        model.add(message);
                    }
                    else
                    {
                        assertTrue(
                            BitUtil.findNextPositivePowerOfTwo(capacityBefore + alignedLength(length)) > maxCapacity ||
                            capacityBefore + alignedLength(length) < 0,
                            "append refused below max capacity " + context);
                    }
                    break;
                }
                case 4:
                case 5:
                {
                    final int limit = 1 + step.a() % 5;
                    final int stopAfter = step.b() % 6;
                    final List<byte[]> consumed = new ArrayList<>();
                    final long headBefore = ring.head();
                    final int sizeBefore = ring.size();
                    final int bytes = ring.consume((buffer, offset, length, headOffset) ->
                    {
                        if (consumed.size() == stopAfter)
                        {
                            return false;
                        }
                        final byte[] message = new byte[length];
                        buffer.getBytes(offset, message);
                        consumed.add(message);
                        return true;
                    }, limit);
                    history.add("consume(limit=" + limit + ", stopAfter=" + stopAfter + ")=" + bytes);

                    final List<byte[]> expected = new ArrayList<>();
                    for (int j = 0; j < Math.min(limit, stopAfter) && !model.isEmpty(); j++)
                    {
                        expected.add(model.poll());
                    }
                    assertMessages(expected, consumed, context);
                    assertEquals(headBefore + bytes, ring.head(), "head advanced by bytes " + context);
                    assertEquals(sizeBefore - bytes, ring.size(), "size reduced by bytes " + context);
                    break;
                }
                case 6:
                case 7:
                {
                    // iterate, then iterate again from each reported head offset
                    final List<byte[]> all = new ArrayList<>();
                    final List<Integer> headOffsets = new ArrayList<>();
                    final int bytes = ring.forEach((buffer, offset, length, headOffset) ->
                    {
                        final byte[] message = new byte[length];
                        buffer.getBytes(offset, message);
                        all.add(message);
                        headOffsets.add(headOffset);
                        return true;
                    }, Integer.MAX_VALUE);
                    assertMessages(new ArrayList<>(model), all, context);
                    assertEquals(ring.size(), bytes, "forEach bytes " + context);

                    if (!headOffsets.isEmpty())
                    {
                        final int index = step.a() % headOffsets.size();
                        final int from = headOffsets.get(index);
                        final List<byte[]> rest = new ArrayList<>();
                        ring.forEach(from, (buffer, offset, length, headOffset) ->
                        {
                            final byte[] message = new byte[length];
                            buffer.getBytes(offset, message);
                            rest.add(message);
                            return true;
                        }, Integer.MAX_VALUE);
                        assertMessages(all.subList(index + 1, all.size()), rest, "forEach(" + from + ") " + context);
                    }
                    break;
                }
                case 8:
                {
                    final List<byte[]> limited = new ArrayList<>();
                    final int limit = step.a() % 4;
                    ring.forEach((buffer, offset, length, headOffset) ->
                    {
                        final byte[] message = new byte[length];
                        buffer.getBytes(offset, message);
                        limited.add(message);
                        return true;
                    }, limit);
                    assertMessages(
                        new ArrayList<>(model).subList(0, Math.min(limit, model.size())), limited, context);
                    break;
                }
                default:
                    if (0 == step.b() % 4)
                    {
                        final int required = Math.min(step.a(), maxCapacity);
                        ring.reset(required);
                        history.add("reset(" + required + ")");
                        model.clear();
                    }
                    break;
            }

            assertEquals(model.isEmpty(), ring.isEmpty(), "isEmpty " + context);
            assertTrue(ring.capacity() <= maxCapacity, "capacity " + context);
            assertTrue(ring.size() <= ring.capacity(), "size <= capacity " + context);
            int minimumSize = 0;
            for (final byte[] message : model)
            {
                minimumSize += alignedLength(message.length);
            }
            assertTrue(ring.size() >= minimumSize, "size " + ring.size() + " < " + minimumSize + " " + context);
        }
    }

    static void assertMessages(final List<byte[]> expected, final List<byte[]> actual, final String context)
    {
        final List<String> e = new ArrayList<>();
        expected.forEach(m -> e.add(Arrays.toString(m)));
        final List<String> a = new ArrayList<>();
        actual.forEach(m -> a.add(Arrays.toString(m)));
        assertEquals(e, a, context);
    }

    @Provide
    Arbitrary<Integer> initialCapacities()
    {
        return Arbitraries.of(0, 8, 16, 64, 100);
    }

    @Provide
    Arbitrary<Integer> maxCapacities()
    {
        return Arbitraries.of(64, 128, 256, 1024);
    }
}
