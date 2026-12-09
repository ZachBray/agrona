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
package org.agrona.collections;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.agrona.collections.MapOracleTest.OpSeed;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Objects;
import java.util.Queue;

import static org.agrona.collections.Oracle.op;
import static org.agrona.collections.Oracle.select;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based tests which check {@link IntArrayList} against {@link ArrayList} and {@link IntArrayQueue} against
 * {@link ArrayDeque} as test oracles.
 */
class SequenceOracleTest
{
    static final List<Integer> NULL_VALUES = List.of(Integer.MIN_VALUE, 0, -1);

    /**
     * Elements including {@code null} and every null value used.
     */
    static final List<Integer> ELEMENTS = Arrays.asList(0, 1, 2, -1, 42, Integer.MIN_VALUE, Integer.MAX_VALUE, null);

    static final int LIST_OP_COUNT = 44;

    @Provide
    Arbitrary<List<OpSeed>> opSeeds()
    {
        final Arbitrary<Integer> index = Arbitraries.integers().between(0, 63);
        return Combinators.combine(
            Arbitraries.integers().between(0, LIST_OP_COUNT - 1),
            index,
            index,
            index,
            Arbitraries.integers().between(0, 11))
            .as(OpSeed::new)
            .list().ofMinSize(1).ofMaxSize(120);
    }

    @Provide
    Arbitrary<Integer> nullValues()
    {
        return Arbitraries.of(NULL_VALUES);
    }

    static Integer boxed(final int value, final int nullValue)
    {
        return value == nullValue ? null : value;
    }

    static int unboxed(final Integer value, final int nullValue)
    {
        return null == value ? nullValue : value;
    }

    static IntArrayList intArrayList(final int nullValue, final Integer... values)
    {
        final IntArrayList list = new IntArrayList(1, nullValue);
        list.addAll(Arrays.asList(values));
        return list;
    }

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void intArrayList(
        @ForAll("nullValues") final int nullValue,
        @ForAll("nullValues") final int otherNullValue,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final IntArrayList sut = new IntArrayList(1, nullValue);
        final int nv = nullValue;

        final List<Oracle.Op<IntArrayList, List<Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            // A value equal to the null value is, by design, the same as null.
            final Integer x = boxed(unboxed(ELEMENTS.get(s.value() % ELEMENTS.size()), nv), nv);
            final Integer y = boxed(unboxed(ELEMENTS.get(s.value2() % ELEMENTS.size()), nv), nv);
            final int ix = unboxed(x, nv);
            final int key = s.key();
            final int seed = s.seed();
            // Other list with a possibly different null value. Values equal to its null value become null.
            final IntArrayList other = intArrayList(otherNullValue, x, y, x);
            final List<Integer> otherView = new ArrayList<>(other);

            switch (s.code())
            {
                case 0:
                case 1:
                case 2:
                    ops.add(op("add(" + x + ")", list -> list.add(x)));
                    break;
                case 3:
                    ops.add(op("add(i, " + x + ")", list ->
                    {
                        list.add(key % (list.size() + 1), x);
                        return null;
                    }));
                    break;
                case 4:
                    ops.add(op("set(i, " + x + ")", list -> list.set(key % (list.size() + 1), x)));
                    break;
                case 5:
                    ops.add(op("get(i)", list -> list.get(key % (list.size() + 1))));
                    break;
                case 6:
                    ops.add(op("remove(int i)", list -> list.remove(key % (list.size() + 1))));
                    break;
                case 7:
                    ops.add(op("remove(Object " + x + ")", list -> list.remove((Object)x)));
                    break;
                case 8:
                    ops.add(op(
                        "indexOf/lastIndexOf/contains(" + x + ")",
                        list -> list.indexOf(x) + " " + list.lastIndexOf(x) + " " + list.contains(x)));
                    break;
                case 9:
                    ops.add(op("addAll(" + Arrays.asList(x, y) + ")", list -> list.addAll(Arrays.asList(x, y))));
                    break;
                case 10:
                    ops.add(op(
                        "addAll(i, " + Arrays.asList(x, y) + ")",
                        list -> list.addAll(key % (list.size() + 1), Arrays.asList(x, y))));
                    break;
                case 11:
                    ops.add(op(
                        "removeAll(" + Arrays.asList(x, y) + ")", list -> list.removeAll(Arrays.asList(x, y))));
                    break;
                case 12:
                    ops.add(op(
                        "retainAll(" + Arrays.asList(x, y) + ")", list -> list.retainAll(Arrays.asList(x, y))));
                    break;
                case 13:
                    ops.add(op(
                        "removeIf(seed=" + seed + ")", list -> list.removeIf(e -> select(e, seed, 3))));
                    break;
                case 14:
                    ops.add(op("iterator remove(seed=" + seed + ")", list ->
                    {
                        final List<Integer> visited = new ArrayList<>();
                        final Iterator<Integer> it = list.iterator();
                        while (it.hasNext())
                        {
                            final Integer e = it.next();
                            visited.add(e);
                            if (select(e, seed, 3))
                            {
                                it.remove();
                            }
                        }
                        return visited;
                    }));
                    break;
                case 15:
                    ops.add(op("listIterator set/add(seed=" + seed + ", " + x + ")", list ->
                    {
                        final List<Integer> visited = new ArrayList<>();
                        final ListIterator<Integer> it = list.listIterator();
                        while (it.hasNext())
                        {
                            final Integer e = it.next();
                            visited.add(e);
                            if (select(e, seed, 3))
                            {
                                it.set(x);
                            }
                            else if (select(e, seed + 1, 3))
                            {
                                it.add(y);
                            }
                        }
                        visited.add(it.previousIndex());
                        return visited;
                    }));
                    break;
                case 16:
                    ops.add(op("subList(a, b).clear()", list ->
                    {
                        final int from = key % (list.size() + 1);
                        final int to = from + (s.value2() % (list.size() - from + 1));
                        final List<Integer> copy = new ArrayList<>(list.subList(from, to));
                        list.subList(from, to).clear();
                        return copy;
                    }));
                    break;
                case 17:
                    ops.add(op("sort(nullsFirst)", list ->
                    {
                        list.sort(Comparator.nullsFirst(Comparator.naturalOrder()));
                        return null;
                    }));
                    break;
                case 18:
                    ops.add(op(
                        "replaceAll(seed=" + seed + ", " + x + ")",
                        list ->
                        {
                            list.replaceAll(e -> select(e, seed, 2) ? x : e);
                            return null;
                        }));
                    break;
                case 19:
                    ops.add(op(
                        "toArray / hashCode / equals",
                        list -> Arrays.asList(list.toArray()) + " " + list.hashCode() + " " +
                            list.equals(new ArrayList<>(list)) + " " + new ArrayList<>(list).equals(list)));
                    break;
                case 20:
                    ops.add(op(
                        "containsAll(" + Arrays.asList(x, y) + ")", list -> list.containsAll(Arrays.asList(x, y))));
                    break;
                // ---------------------------- primitive specialisations ----------------------------
                case 21:
                case 22:
                    ops.add(op("addInt(" + ix + ")", list -> list.addInt(ix), list -> list.add(x)));
                    break;
                case 23:
                    ops.add(op(
                        "addInt(i, " + ix + ")",
                        list ->
                        {
                            list.addInt(key % (list.size() + 1), ix);
                            return null;
                        },
                        list ->
                        {
                            list.add(key % (list.size() + 1), x);
                            return null;
                        }));
                    break;
                case 24:
                    ops.add(op(
                        "setInt(i, " + ix + ")",
                        list -> list.setInt(key % (list.size() + 1), ix),
                        list -> unboxed(list.set(key % (list.size() + 1), x), nv)));
                    break;
                case 25:
                    ops.add(op(
                        "getInt(i)",
                        list -> list.getInt(key % (list.size() + 1)),
                        list -> unboxed(list.get(key % (list.size() + 1)), nv)));
                    break;
                case 26:
                    ops.add(op(
                        "removeAt(i)",
                        list -> list.removeAt(key % (list.size() + 1)),
                        list -> unboxed(list.remove(key % (list.size() + 1)), nv)));
                    break;
                case 27:
                    ops.add(op(
                        "fastUnorderedRemove(i)",
                        list -> list.fastUnorderedRemove(key % (list.size() + 1)),
                        list ->
                        {
                            final int index = key % (list.size() + 1);
                            final Integer value = list.get(index);
                            list.set(index, list.get(list.size() - 1));
                            list.remove(list.size() - 1);
                            return unboxed(value, nv);
                        }));
                    break;
                case 28:
                    ops.add(op("removeInt(" + ix + ")", list -> list.removeInt(ix), list -> list.remove((Object)x)));
                    break;
                case 29:
                    ops.add(op(
                        "fastUnorderedRemoveInt(" + ix + ")",
                        list -> list.fastUnorderedRemoveInt(ix),
                        list ->
                        {
                            final int index = list.indexOf(x);
                            if (-1 == index)
                            {
                                return false;
                            }
                            list.set(index, list.get(list.size() - 1));
                            list.remove(list.size() - 1);
                            return true;
                        }));
                    break;
                case 30:
                    ops.add(op(
                        "indexOf/lastIndexOf/containsInt(int " + ix + ")",
                        list -> list.indexOf(ix) + " " + list.lastIndexOf(ix) + " " + list.containsInt(ix),
                        list -> list.indexOf(x) + " " + list.lastIndexOf(x) + " " + list.contains(x)));
                    break;
                case 31:
                    ops.add(op("pushInt(" + ix + ")", list ->
                    {
                        list.pushInt(ix);
                        return null;
                    }, list ->
                    {
                        list.add(x);
                        return null;
                    }));
                    break;
                case 32:
                    ops.add(op(
                        "popInt()",
                        IntArrayList::popInt,
                        list -> unboxed(list.remove(list.size() - 1), nv)));
                    break;
                case 33:
                    ops.add(op(
                        "addAll(IntArrayList" + other + " nullValue=" + otherNullValue + ")",
                        list -> list.addAll(other),
                        list -> list.addAll(otherView)));
                    break;
                case 34:
                    ops.add(op(
                        "addAll(i, IntArrayList" + other + " nullValue=" + otherNullValue + ")",
                        list -> list.addAll(key % (list.size() + 1), other),
                        list -> list.addAll(key % (list.size() + 1), otherView)));
                    break;
                case 35:
                    ops.add(op(
                        "containsAll(IntArrayList" + other + " nullValue=" + otherNullValue + ")",
                        list -> list.containsAll(other),
                        list -> list.containsAll(otherView)));
                    break;
                case 36:
                    ops.add(op(
                        "retainAll(IntArrayList" + other + " nullValue=" + otherNullValue + ")",
                        list -> list.retainAll(other),
                        list -> list.retainAll(otherView)));
                    break;
                case 37:
                    ops.add(op(
                        "removeAll(IntArrayList" + other + " nullValue=" + otherNullValue + ")",
                        list -> list.removeAll(other),
                        list -> list.removeAll(otherView)));
                    break;
                case 38:
                    ops.add(op(
                        "removeIfInt(seed=" + seed + ")",
                        list -> list.removeIfInt(e -> select(boxed(e, nv), seed, 3)),
                        list -> list.removeIf(e -> select(e, seed, 3))));
                    break;
                case 39:
                    ops.add(op(
                        "toIntArray / intStream / forEachInt / forEachOrderedInt",
                        list ->
                        {
                            final List<Integer> each = new ArrayList<>();
                            list.forEachInt(each::add);
                            final List<Integer> ordered = new ArrayList<>();
                            list.forEachOrderedInt(ordered::add);
                            final int[] dst = new int[s.value2() % 5];
                            final int[] copied = list.toIntArray(dst);
                            return Arrays.toString(list.toIntArray()) + " " +
                                Arrays.toString(list.intStream().toArray()) + " " + each + " " + ordered + " " +
                                Arrays.toString(Arrays.copyOf(copied, list.size())) + " " +
                                (copied == dst) + " " + (dst.length == list.size());
                        },
                        list ->
                        {
                            final int[] expected = list.stream().mapToInt(e -> unboxed(e, nv)).toArray();
                            return Arrays.toString(expected) + " " + Arrays.toString(expected) + " " +
                                Arrays.toString(expected) + " " + Arrays.toString(expected) + " " +
                                Arrays.toString(expected) + " " + (s.value2() % 5 == list.size()) + " " +
                                (s.value2() % 5 == list.size());
                        }));
                    break;
                case 40:
                    ops.add(op("trimToSize / ensureCapacity", list ->
                    {
                        if (0 == seed % 2)
                        {
                            list.trimToSize();
                        }
                        else
                        {
                            list.ensureCapacity(s.value2());
                        }
                        return null;
                    }, list -> null));
                    break;
                case 41:
                {
                    ops.add(op(
                        "equals(IntArrayList nullValue=" + otherNullValue + ")",
                        list ->
                        {
                            final IntArrayList copy = new IntArrayList(1, otherNullValue);
                            copy.addAll(list);
                            final List<Integer> copyView = new ArrayList<>(copy);
                            return copyView + " " + copy.equals(list) + " " + list.equals(copy) + " " +
                                list.equals((Object)copy) + " " + (copy.hashCode() == list.hashCode());
                        },
                        list ->
                        {
                            // Values equal to the other null value become null when added to the copy
                            final List<Integer> copyView = new ArrayList<>();
                            for (final Integer e : list)
                            {
                                copyView.add(Objects.equals(e, otherNullValue) ? null : e);
                            }
                            final boolean equal = copyView.equals(list);
                            return copyView + " " + equal + " " + equal + " " + equal + " " +
                                (copyView.hashCode() == list.hashCode());
                        }));
                    break;
                }
                case 42:
                    ops.add(op("wrap(copy)", list ->
                    {
                        final int[] array = Arrays.copyOf(list.toIntArray(), list.size() + s.value2() % 3);
                        list.wrap(array, list.size());
                        return null;
                    }, list -> null));
                    break;
                default:
                    ops.add(op("clear() if seed == 0", list ->
                    {
                        if (0 == seed)
                        {
                            list.clear();
                        }
                        return null;
                    }));
                    break;
            }
        }

        Oracle.run(sut, new ArrayList<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            assertEquals(expected, new ArrayList<>(actual), "elements");
            for (int i = 0; i < expected.size(); i++)
            {
                assertEquals(expected.get(i), actual.get(i), "get(" + i + ")");
                assertEquals(unboxed(expected.get(i), nv), actual.getInt(i), "getInt(" + i + ")");
            }
            assertTrue(actual.equals(expected), "actual.equals(expected)");
            assertTrue(expected.equals(actual), "expected.equals(actual)");
            assertEquals(expected.hashCode(), actual.hashCode(), "hashCode");
            assertEquals(expected.toString(), actual.toString(), "toString");
        });
    }

    // ------------------------------------------------ IntArrayQueue ---------------------------------------------

    @Property(tries = 1000)
    void intArrayQueue(
        @ForAll("nullValues") final int nullValue,
        @ForAll final boolean avoidAllocation,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final IntArrayQueue sut = new IntArrayQueue(IntArrayQueue.MIN_CAPACITY, nullValue, avoidAllocation);
        final int nv = nullValue;

        final List<Oracle.Op<IntArrayQueue, Queue<Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            // A value equal to the null value is, by design, the same as null.
            final Integer x = boxed(unboxed(ELEMENTS.get(s.value() % ELEMENTS.size()), nv), nv);
            final int ix = unboxed(x, nv);
            final int seed = s.seed();

            switch (s.code() % 16)
            {
                case 0:
                case 1:
                case 2:
                case 3:
                    ops.add(op("offer(" + x + ")", queue -> queue.offer(x)));
                    break;
                case 4:
                case 5:
                    ops.add(op("addInt(" + ix + ")", queue -> queue.addInt(ix), queue -> queue.add(x)));
                    break;
                case 6:
                    ops.add(op("poll()", Queue::poll));
                    break;
                case 7:
                    ops.add(op("pollInt()", IntArrayQueue::pollInt, queue -> unboxed(queue.poll(), nv)));
                    break;
                case 8:
                    ops.add(op("peek() / peekInt()",
                        queue -> queue.peek() + " " + queue.peekInt(),
                        queue -> queue.peek() + " " + unboxed(queue.peek(), nv)));
                    break;
                case 9:
                    ops.add(op("remove()", Queue::remove));
                    break;
                case 10:
                    ops.add(op("element()", Queue::element));
                    break;
                case 11:
                    ops.add(op("removeInt()", IntArrayQueue::removeInt, queue -> unboxed(queue.remove(), nv)));
                    break;
                case 12:
                    ops.add(op("elementInt()", IntArrayQueue::elementInt, queue -> unboxed(queue.element(), nv)));
                    break;
                case 13:
                    ops.add(op("contains(" + x + ")", queue -> null == x ? null : queue.contains(x)));
                    break;
                case 14:
                    ops.add(op(
                        "iterate twice / forEachInt / toArray",
                        queue ->
                        {
                            final List<Integer> first = new ArrayList<>();
                            final IntArrayQueue.IntIterator it = queue.iterator();
                            while (it.hasNext())
                            {
                                first.add(it.nextValue());
                            }
                            final List<Integer> second = new ArrayList<>();
                            queue.forEach(second::add);
                            final List<Integer> third = new ArrayList<>();
                            queue.forEachInt(third::add);
                            return first + " " + second + " " + third + " " + Arrays.toString(queue.toArray()) +
                                " " + queue.toString();
                        },
                        queue ->
                        {
                            final List<Integer> elements = new ArrayList<>(queue);
                            return elements + " " + elements + " " + elements + " " +
                                Arrays.toString(queue.toArray()) + " " + elements;
                        }));
                    break;
                default:
                    ops.add(op("clear() if seed == 0", queue ->
                    {
                        if (0 == seed % 4)
                        {
                            queue.clear();
                        }
                        return null;
                    }));
                    break;
            }
        }

        Oracle.run(sut, new ArrayDeque<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            assertEquals(new ArrayList<>(expected), new ArrayList<>(actual), "elements");
            assertEquals(expected.peek(), actual.peek(), "peek");
        });
    }
}
