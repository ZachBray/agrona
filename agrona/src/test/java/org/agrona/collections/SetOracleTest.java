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
import org.agrona.collections.MapOracleTest.BadHashKey;
import org.agrona.collections.MapOracleTest.OpSeed;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.agrona.collections.MapOracleTest.INT_KEYS;
import static org.agrona.collections.MapOracleTest.LONG_KEYS;
import static org.agrona.collections.MapOracleTest.LOAD_FACTORS;
import static org.agrona.collections.MapOracleTest.OBJECT_KEYS;
import static org.agrona.collections.MapOracleTest.nextThrows;
import static org.agrona.collections.Oracle.multiset;
import static org.agrona.collections.Oracle.op;
import static org.agrona.collections.Oracle.select;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based tests which check the {@link Set} implementations against {@link HashSet} as a test oracle.
 */
class SetOracleTest
{
    static final int GENERIC_OP_COUNT = 20;
    static final int OP_COUNT = 32;

    record SetConfig(int initialCapacity, float loadFactor, boolean avoidAllocation)
    {
    }

    @Provide
    Arbitrary<SetConfig> configs()
    {
        return Combinators.combine(
            Arbitraries.integers().between(0, 20),
            Arbitraries.of(0, 1, 2, 3),
            Arbitraries.of(true, false))
            .as((capacity, lf, avoid) -> new SetConfig(capacity, LOAD_FACTORS[lf], avoid));
    }

    @Provide
    Arbitrary<List<OpSeed>> opSeeds()
    {
        final Arbitrary<Integer> index = Arbitraries.integers().between(0, 63);
        return Combinators.combine(
            Arbitraries.integers().between(0, OP_COUNT - 1),
            index,
            index,
            index,
            Arbitraries.integers().between(0, 11))
            .as(OpSeed::new)
            .list().ofMinSize(1).ofMaxSize(120);
    }

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void intHashSet(@ForAll("configs") final SetConfig config, @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final IntHashSet sut = new IntHashSet(config.initialCapacity(), config.loadFactor(), config.avoidAllocation());
        final List<Integer> elements = INT_KEYS;

        checkSet(sut, seeds, elements, s ->
        {
            final int x = elements.get(s.key() % elements.size());
            final int y = elements.get(s.value() % elements.size());
            final int seed = s.seed();
            final IntHashSet other = new IntHashSet();
            other.add(x);
            other.add(y);
            switch (s.code() % 11)
            {
                case 0:
                    return op("add(int " + x + ")", set -> ((IntHashSet)set).add(x), set -> set.add(x));
                case 1:
                    return op("remove(int " + x + ")", set -> ((IntHashSet)set).remove(x), set -> set.remove(x));
                case 2:
                    return op("contains(int " + x + ")", set -> ((IntHashSet)set).contains(x), set -> set.contains(x));
                case 3:
                    return op(
                        "addAll(IntHashSet " + other + ")",
                        set -> ((IntHashSet)set).addAll(other),
                        set -> set.addAll(other));
                case 4:
                    return op(
                        "removeAll(IntHashSet " + other + ")",
                        set -> ((IntHashSet)set).removeAll(other),
                        set -> set.removeAll(other));
                case 5:
                {
                    final IntHashSet retain = new IntHashSet();
                    for (final int e : elements)
                    {
                        if (!select(e, seed, 2))
                        {
                            retain.add(e);
                        }
                    }
                    return op(
                        "retainAll(IntHashSet " + retain + ")",
                        set -> ((IntHashSet)set).retainAll(retain),
                        set -> set.retainAll(retain));
                }
                case 6:
                    return op(
                        "containsAll(IntHashSet " + other + ")",
                        set -> ((IntHashSet)set).containsAll(other),
                        set -> set.containsAll(other));
                case 7:
                    return op(
                        "difference(IntHashSet " + other + ")",
                        set ->
                        {
                            final IntHashSet difference = ((IntHashSet)set).difference(other);
                            return null == difference ? null : new HashSet<>(difference);
                        },
                        set ->
                        {
                            final Set<Integer> difference = new HashSet<>(set);
                            difference.removeAll(other);
                            return difference.isEmpty() ? null : difference;
                        });
                case 8:
                    return op(
                        "removeIfInt(seed=" + seed + ")",
                        set -> ((IntHashSet)set).removeIfInt(e -> select(e, seed, 3)),
                        set -> set.removeIf(e -> select(e, seed, 3)));
                case 9:
                    return op(
                        "iterator nextValue remove(seed=" + seed + ")",
                        set ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            final IntHashSet.IntIterator it = ((IntHashSet)set).iterator();
                            while (it.hasNext())
                            {
                                final int e = it.nextValue();
                                visited.add(e);
                                if (select(e, seed, 3))
                                {
                                    it.remove();
                                }
                            }
                            return Arrays.asList(multiset(visited), nextThrows(it));
                        },
                        set -> MapOracleTest.iterateRemoving(set.iterator(), seed));
                default:
                    return op(
                        "copy() into same capacity then compare",
                        set ->
                        {
                            final IntHashSet source = (IntHashSet)set;
                            final IntHashSet copy = new IntHashSet(
                                source.capacity(), source.loadFactor(), config.avoidAllocation());
                            if (copy.capacity() != source.capacity())
                            {
                                return true; // copy requires equal capacity which a fresh set may not have
                            }
                            copy.copy(source);
                            return copy.equals(source) && source.equals(copy) && copy.size() == source.size() &&
                                new HashSet<>(copy).equals(source);
                        },
                        set -> true);
            }
        });
    }

    @Property(tries = 1000)
    void longHashSet(@ForAll("configs") final SetConfig config, @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final LongHashSet sut = new LongHashSet(
            config.initialCapacity(), config.loadFactor(), config.avoidAllocation());
        final List<Long> elements = LONG_KEYS;

        checkSet(sut, seeds, elements, s ->
        {
            final long x = elements.get(s.key() % elements.size());
            final LongHashSet other = new LongHashSet();
            other.add(x);
            other.add(elements.get(s.value() % elements.size()));
            switch (s.code() % 4)
            {
                case 0:
                    return op("add(long " + x + ")", set -> ((LongHashSet)set).add(x), set -> set.add(x));
                case 1:
                    return op("remove(long " + x + ")", set -> ((LongHashSet)set).remove(x), set -> set.remove(x));
                case 2:
                    return op(
                        "removeAll(LongHashSet " + other + ")",
                        set -> ((LongHashSet)set).removeAll(other),
                        set -> set.removeAll(other));
                default:
                    return op(
                        "retainAll(LongHashSet " + other + ")",
                        set -> ((LongHashSet)set).retainAll(other),
                        set -> set.retainAll(other));
            }
        });
    }

    @Property(tries = 1000)
    void objectHashSet(@ForAll("configs") final SetConfig config, @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final ObjectHashSet<BadHashKey> sut = new ObjectHashSet<>(
            config.initialCapacity(), config.loadFactor(), config.avoidAllocation());
        final List<BadHashKey> elements = OBJECT_KEYS;

        checkSet(sut, seeds, elements, s ->
        {
            final BadHashKey x = elements.get(s.key() % elements.size());
            final ObjectHashSet<BadHashKey> other = new ObjectHashSet<>();
            other.add(x);
            other.add(elements.get(s.value() % elements.size()));
            switch (s.code() % 4)
            {
                case 0:
                    return op(
                        "addAll(ObjectHashSet " + other + ")",
                        set -> ((ObjectHashSet<BadHashKey>)set).addAll(other),
                        set -> set.addAll(other));
                case 1:
                    return op(
                        "removeAll(ObjectHashSet " + other + ")",
                        set -> ((ObjectHashSet<BadHashKey>)set).removeAll(other),
                        set -> set.removeAll(other));
                case 2:
                    return op(
                        "difference(ObjectHashSet " + other + ")",
                        set ->
                        {
                            final ObjectHashSet<BadHashKey> difference =
                                ((ObjectHashSet<BadHashKey>)set).difference(other);
                            return null == difference ? null : new HashSet<>(difference);
                        },
                        set ->
                        {
                            final Set<BadHashKey> difference = new HashSet<>(set);
                            difference.removeAll(other);
                            return difference.isEmpty() ? null : difference;
                        });
                default:
                    return op(
                        "copy() into same capacity then compare",
                        set ->
                        {
                            final ObjectHashSet<BadHashKey> source = (ObjectHashSet<BadHashKey>)set;
                            final ObjectHashSet<BadHashKey> copy = new ObjectHashSet<>(
                                source.capacity(), source.loadFactor(), config.avoidAllocation());
                            if (copy.capacity() != source.capacity())
                            {
                                return true; // copy requires equal capacity which a fresh set may not have
                            }
                            copy.copy(source);
                            return copy.equals(source) && source.equals(copy) && copy.size() == source.size() &&
                                new HashSet<>(copy).equals(source);
                        },
                        set -> true);
            }
        });
    }

    static <T> void checkSet(
        final Set<T> sut,
        final List<OpSeed> seeds,
        final List<T> elements,
        final Function<OpSeed, Oracle.Op<Set<T>, Set<T>>> specialisedOps)
    {
        final List<Oracle.Op<Set<T>, Set<T>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            ops.add(s.code() < GENERIC_OP_COUNT ? setOp(s, elements) : specialisedOps.apply(s));
        }

        Oracle.run(sut, new HashSet<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            assertEquals(multiset(expected), multiset(actual), "elements");
            assertTrue(actual.equals(expected), "actual.equals(expected)");
            assertTrue(expected.equals(actual), "expected.equals(actual)");
            assertEquals(expected.hashCode(), actual.hashCode(), "hashCode");
            for (final T e : elements)
            {
                assertEquals(expected.contains(e), actual.contains(e), "contains(" + e + ")");
            }
        });
    }

    @SuppressWarnings("MethodLength")
    static <T> Oracle.Op<Set<T>, Set<T>> setOp(final OpSeed s, final List<T> elements)
    {
        final T x = elements.get(s.key() % elements.size());
        final T y = elements.get(s.value() % elements.size());
        final int seed = s.seed();

        switch (s.code())
        {
            case 0:
            case 1:
            case 2:
            case 3:
                return op("add(" + x + ")", set -> set.add(x));
            case 4:
            case 5:
                return op("remove(" + x + ")", set -> set.remove(x));
            case 6:
                return op("contains(" + x + ")", set -> set.contains(x));
            case 7:
                return op("addAll(" + List.of(x, y) + ")", set -> set.addAll(List.of(x, y)));
            case 8:
                return op("removeAll(" + Arrays.asList(x, y, x) + ")", set -> set.removeAll(Arrays.asList(x, y, x)));
            case 9:
            {
                final List<T> retain = new ArrayList<>();
                for (final T e : elements)
                {
                    if (!select(e, seed, 2))
                    {
                        retain.add(e);
                    }
                }
                return op("retainAll(" + retain + ")", set -> set.retainAll(retain));
            }
            case 10:
                return op("removeIf(seed=" + seed + ")", set -> set.removeIf(e -> select(e, seed, 3)));
            case 11:
                return op("iterator remove(seed=" + seed + ")", set -> iterate(set.iterator(), seed));
            case 12:
                return op("toArray()", set -> multiset(set.toArray()));
            case 13:
            {
                final int length = seed;
                return op("toArray(new Object[" + length + "])", set -> toArrayDescription(set, length));
            }
            case 14:
                return op("containsAll(" + List.of(x, y) + ")", set -> set.containsAll(List.of(x, y)));
            case 15:
                return op("clear() if seed == 0", set ->
                {
                    if (0 == seed)
                    {
                        set.clear();
                    }
                    return null;
                });
            case 16:
                return op("forEach", set ->
                {
                    final List<Object> visited = new ArrayList<>();
                    set.forEach(visited::add);
                    return multiset(visited);
                });
            case 17:
            {
                final List<T> many = new ArrayList<>();
                for (final T e : elements)
                {
                    if (!select(e, seed, 4))
                    {
                        many.add(e);
                    }
                }
                return op("addAll(" + many + ")", set -> set.addAll(many));
            }
            case 18:
                return op("compact()", set -> Oracle.compact(set), set -> null);
            default:
                return op("removeAll(large HashSet)", set ->
                {
                    final Set<T> remove = new HashSet<>();
                    for (final T e : elements)
                    {
                        if (select(e, seed, 3))
                        {
                            remove.add(e);
                        }
                    }
                    return set.removeAll(remove);
                });
        }
    }

    static Object iterate(final Iterator<?> it, final int seed)
    {
        return MapOracleTest.iterateRemoving(it, seed);
    }

    static Object toArrayDescription(final Set<?> set, final int length)
    {
        final Object sentinel = "sentinel";
        final Object[] array = new Object[length];
        Arrays.fill(array, sentinel);
        final Object[] result = set.toArray(array);
        final int size = set.size();

        final List<Object> description = new ArrayList<>();
        description.add(result.length);
        description.add(result == array);
        description.add(multiset(Arrays.copyOf(result, size)));
        if (result.length > size)
        {
            description.add(result[size]);
            description.add(multiset(Arrays.copyOfRange(result, size + 1, result.length)));
        }

        return description;
    }
}
