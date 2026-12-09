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

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.agrona.collections.Oracle.copyEntries;
import static org.agrona.collections.Oracle.multiset;
import static org.agrona.collections.Oracle.op;
import static org.agrona.collections.Oracle.select;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based tests which check the {@link Map} implementations against {@link HashMap} as a test oracle.
 */
class MapOracleTest
{
    static final float[] LOAD_FACTORS = { 0.1f, 0.5f, 0.65f, 0.9f };

    /**
     * Keys that are likely to collide in small tables as well as the extremes.
     */
    static final List<Integer> INT_KEYS = List.of(
        0, 1, 2, 3, 4, 5, 6, 7, -1, -2, 8, 16, 32, 64, 128, 1024, Integer.MIN_VALUE, Integer.MAX_VALUE);

    static final List<Long> LONG_KEYS = List.of(
        0L, 1L, 2L, 3L, 4L, 5L, -1L, 8L, 16L, 64L, 1L << 32, -(1L << 32), 1L << 40, Long.MIN_VALUE, Long.MAX_VALUE);

    static final List<Integer> INT_VALUES = List.of(0, 1, 2, 3, -1, 42, Integer.MIN_VALUE, Integer.MAX_VALUE);

    static final List<Long> LONG_VALUES = List.of(0L, 1L, 2L, -1L, 42L, Long.MIN_VALUE, Long.MAX_VALUE);

    static final List<String> STRING_VALUES = List.of("a", "b", "c", "d");

    static final List<BadHashKey> OBJECT_KEYS;

    static
    {
        final List<BadHashKey> keys = new ArrayList<>();
        for (int i = 0; i < 16; i++)
        {
            keys.add(new BadHashKey(i));
        }
        OBJECT_KEYS = List.copyOf(keys);
    }

    /**
     * Key with lots of hash collisions.
     *
     * @param id of the key.
     */
    record BadHashKey(int id)
    {
        public boolean equals(final Object o)
        {
            return o instanceof BadHashKey && ((BadHashKey)o).id == id;
        }

        public int hashCode()
        {
            return id % 3;
        }
    }

    record Config(int initialCapacity, float loadFactor, boolean avoidAllocation)
    {
    }

    @Provide
    Arbitrary<Config> configs()
    {
        return Combinators.combine(
            Arbitraries.integers().between(0, 20),
            Arbitraries.of(0, 1, 2, 3),
            Arbitraries.of(true, false))
            .as((capacity, lf, avoid) -> new Config(capacity, LOAD_FACTORS[lf], avoid));
    }

    @Provide
    Arbitrary<List<Integer>> seeds()
    {
        return Arbitraries.integers().between(0, Integer.MAX_VALUE).list().ofMinSize(1).ofMaxSize(200);
    }

    // -------------------------------------------------------------------------------------------------------------

    @Property(tries = 300)
    void int2IntHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int missingValue,
        @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Int2IntHashMap sut = new Int2IntHashMap(
            config.initialCapacity, config.loadFactor, missingValue, config.avoidAllocation);
        final List<Integer> values = without(INT_VALUES, missingValue);

        checkMap(sut, seeds, INT_KEYS, values, false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void long2LongHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingLongs") final long missingValue,
        @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Long2LongHashMap sut = new Long2LongHashMap(
            config.initialCapacity, config.loadFactor, missingValue, config.avoidAllocation);
        final List<Long> values = without(LONG_VALUES, missingValue);

        checkMap(sut, seeds, LONG_KEYS, values, false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void int2ObjectHashMap(@ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Int2ObjectHashMap<String> sut = new Int2ObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, INT_KEYS, STRING_VALUES, false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void int2NullableObjectHashMap(
        @ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Int2NullableObjectHashMap<String> sut = new Int2NullableObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, INT_KEYS, withNull(STRING_VALUES), true, config.avoidAllocation);
    }

    @Property(tries = 300)
    void long2ObjectHashMap(@ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Long2ObjectHashMap<String> sut = new Long2ObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, LONG_KEYS, STRING_VALUES, false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void long2NullableObjectHashMap(
        @ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Long2NullableObjectHashMap<String> sut = new Long2NullableObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, LONG_KEYS, withNull(STRING_VALUES), true, config.avoidAllocation);
    }

    @Property(tries = 300)
    void object2IntHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int missingValue,
        @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Object2IntHashMap<BadHashKey> sut = new Object2IntHashMap<>(
            config.initialCapacity, config.loadFactor, missingValue, config.avoidAllocation);

        checkMap(sut, seeds, OBJECT_KEYS, without(INT_VALUES, missingValue), false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void object2LongHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingLongs") final long missingValue,
        @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Object2LongHashMap<BadHashKey> sut = new Object2LongHashMap<>(
            config.initialCapacity, config.loadFactor, missingValue, config.avoidAllocation);

        checkMap(sut, seeds, OBJECT_KEYS, without(LONG_VALUES, missingValue), false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void object2ObjectHashMap(
        @ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Object2ObjectHashMap<BadHashKey, String> sut = new Object2ObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, OBJECT_KEYS, STRING_VALUES, false, config.avoidAllocation);
    }

    @Property(tries = 300)
    void object2NullableObjectHashMap(
        @ForAll("configs") final Config config, @ForAll("intOpSeeds") final List<OpSeed> seeds)
    {
        final Object2NullableObjectHashMap<BadHashKey, String> sut = new Object2NullableObjectHashMap<>(
            config.initialCapacity, config.loadFactor, config.avoidAllocation);

        checkMap(sut, seeds, OBJECT_KEYS, withNull(STRING_VALUES), true, config.avoidAllocation);
    }

    // -------------------------------------------------------------------------------------------------------------

    @Provide
    Arbitrary<Integer> missingInts()
    {
        return Arbitraries.of(-1, 0, 42, Integer.MIN_VALUE);
    }

    @Provide
    Arbitrary<Long> missingLongs()
    {
        return Arbitraries.of(-1L, 0L, 42L, Long.MIN_VALUE);
    }

    /**
     * Indices into the key and value domains plus an operation code and a seed for functions and predicates.
     * Kept as indices so the same seeds can drive maps of any key and value type.
     *
     * @param code   of the operation.
     * @param key    index.
     * @param value  index.
     * @param value2 index.
     * @param seed   for predicates and functions.
     */
    record OpSeed(int code, int key, int value, int value2, int seed)
    {
    }

    static final int OP_COUNT = 42;

    @Provide
    Arbitrary<List<OpSeed>> intOpSeeds()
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

    static <T> List<T> without(final List<T> values, final T exclude)
    {
        final List<T> result = new ArrayList<>(values);
        result.remove(exclude);
        return result;
    }

    static <T> List<T> withNull(final List<T> values)
    {
        final List<T> result = new ArrayList<>(values);
        result.add(null);
        return result;
    }

    static <V> V pick(final int seed, final V old, final V given, final V other)
    {
        switch (seed % 4)
        {
            case 0:
                return null;
            case 1:
                return given;
            case 2:
                return other;
            default:
                return old;
        }
    }

    @SuppressWarnings({ "MethodLength", "unchecked", "rawtypes" })
    static <K, V> Oracle.Op<Map<K, V>, Map<K, V>> mapOp(
        final OpSeed s, final List<K> keys, final List<V> values, final boolean avoidAllocation)
    {
        final K k = keys.get(s.key % keys.size());
        final V v = values.get(s.value % values.size());
        final V v2 = values.get(s.value2 % values.size());
        final int seed = s.seed;

        switch (s.code)
        {
            case 0:
            case 1:
            case 2:
            case 3:
                return op("put(" + k + ", " + v + ")", m -> m.put(k, v));
            case 4:
                return op("get(" + k + ")", m -> m.get(k));
            case 5:
            case 6:
                return op("remove(" + k + ")", m -> m.remove(k));
            case 7:
                return op("remove(" + k + ", " + v + ")", m -> m.remove(k, v));
            case 8:
                return op("putIfAbsent(" + k + ", " + v + ")", m -> m.putIfAbsent(k, v));
            case 9:
                return op("replace(" + k + ", " + v + ")", m -> m.replace(k, v));
            case 10:
                return op("replace(" + k + ", " + v + ", " + v2 + ")", m -> m.replace(k, v, v2));
            case 11:
                return op("getOrDefault(" + k + ", " + v + ")", m -> m.getOrDefault(k, v));
            case 12:
            {
                final BiFunction<V, V, V> fn = (a, b) -> pick(seed, a, b, v2);
                return op("merge(" + k + ", " + v + ", seed=" + seed + ")", m -> m.merge(k, v, fn));
            }
            case 13:
            {
                final BiFunction<K, V, V> fn = (key, old) -> pick(seed, old, v, v2);
                return op("compute(" + k + ", seed=" + seed + ")", m -> m.compute(k, fn));
            }
            case 14:
            {
                final Function<K, V> fn = key -> pick(seed, null, v, v2);
                return op("computeIfAbsent(" + k + ", seed=" + seed + ")", m -> m.computeIfAbsent(k, fn));
            }
            case 15:
            {
                final BiFunction<K, V, V> fn = (key, old) -> pick(seed, old, v, v2);
                return op("computeIfPresent(" + k + ", seed=" + seed + ")", m -> m.computeIfPresent(k, fn));
            }
            case 16:
                return op("keySet().remove(" + k + ")", m -> m.keySet().remove(k));
            case 17:
                // Which mapping is removed is unspecified when the value is not unique, so only remove unique ones.
                return op(
                    "values().remove(" + v + ") if unique",
                    m -> multiset(m.values()).getOrDefault(v, 0) > 1 ? null : m.values().remove(v));
            case 18:
                return op(
                    "entrySet().remove(" + k + "=" + v + ")",
                    m -> m.entrySet().remove(new SimpleImmutableEntry<>(k, v)));
            case 19:
                return op(
                    "entrySet().contains(" + k + "=" + v + ")",
                    m -> m.entrySet().contains(new SimpleImmutableEntry<>(k, v)));
            case 20:
                return op("values().contains(" + v + ")", m -> m.values().contains(v));
            case 21:
            case 22:
                return op("entryIterate(seed=" + seed + ", " + v + ")", m -> iterateEntries(m, seed, v));
            case 23:
                return op("keyIterate(seed=" + seed + ")", m -> iterateRemoving(m.keySet().iterator(), seed));
            case 24:
                return op("valueIterate(seed=" + seed + ")", m -> iterateRemoving(m.values().iterator(), seed));
            case 25:
                return op("keySet().removeIf(seed=" + seed + ")", m -> m.keySet().removeIf(x -> select(x, seed, 3)));
            case 26:
                return op("values().removeIf(seed=" + seed + ")", m -> m.values().removeIf(x -> select(x, seed, 3)));
            case 27:
                return op(
                    "entrySet().removeIf(seed=" + seed + ")",
                    m -> m.entrySet().removeIf(e -> select(e.getKey(), seed, 3)));
            case 28:
            {
                final Set<K> retain = new HashSet<>();
                for (final K key : keys)
                {
                    if (!select(key, seed, 2))
                    {
                        retain.add(key);
                    }
                }
                return op("keySet().retainAll(" + retain + ")", m -> m.keySet().retainAll(retain));
            }
            case 29:
                return op(
                    "keySet().removeAll(" + List.of(k) + ")",
                    m -> m.keySet().removeAll(List.of(k)));
            case 30:
                return op(
                    "replaceAll(seed=" + seed + ")",
                    m ->
                    {
                        m.replaceAll((key, old) -> select(key, seed, 2) ? (null == v ? v2 : v) : old);
                        return null;
                    });
            case 31:
                return op(
                    "forEach",
                    m ->
                    {
                        final List<Object> visited = new ArrayList<>();
                        m.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                        return multiset(visited);
                    });
            case 32:
                return op("keySet().toArray()", m -> multiset(m.keySet().toArray()));
            case 33:
                return op("values().toArray()", m -> multiset(m.values().toArray()));
            case 34:
                return op(
                    "entrySet().toArray()",
                    m -> avoidAllocation ? null : multiset(
                        copyEntries(Arrays.asList((Map.Entry<K, V>[])m.entrySet().toArray(new Map.Entry[0])))));
            case 35:
            {
                final Map<K, V> other = new HashMap<>();
                other.put(k, v);
                other.put(keys.get(s.value2 % keys.size()), v2);
                return op("putAll(" + other + ")", m ->
                {
                    m.putAll(other);
                    return null;
                });
            }
            case 36:
                return op("containsKey(" + k + ")", m -> m.containsKey(k));
            case 37:
                return op("containsValue(" + v + ")", m -> m.containsValue(v));
            case 38:
                return op("clear() if seed == 0", m ->
                {
                    if (0 == seed)
                    {
                        m.clear();
                    }
                    return null;
                });
            case 39:
                return op("compact()", m -> Oracle.compact(m), m -> null);
            case 40:
            {
                final Map<K, V> many = new HashMap<>();
                for (final K key : keys)
                {
                    if (!select(key, seed, 4))
                    {
                        many.put(key, null == v ? v2 : v);
                    }
                }
                return op("putAll(" + many + ")", m ->
                {
                    m.putAll(many);
                    return null;
                });
            }
            default:
                return op(
                    "keySet().contains(" + k + ")",
                    m -> m.keySet().contains(k) + " " + m.keySet().size() + " " + m.values().size() + " " +
                        m.entrySet().size());
        }
    }

    static <K, V> Object iterateEntries(final Map<K, V> map, final int seed, final V newValue)
    {
        final List<Object> visited = new ArrayList<>();
        final Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
        while (it.hasNext())
        {
            final Map.Entry<K, V> e = it.next();
            final K key = e.getKey();
            final V value = e.getValue();
            final SimpleImmutableEntry<K, V> copy = new SimpleImmutableEntry<>(key, value);
            final List<Object> record = new ArrayList<>(Arrays.asList(key, value, e.hashCode(), e.equals(copy)));

            if (select(key, seed, 3))
            {
                it.remove();
                record.add("removed");
            }
            else if (select(key, seed + 1, 3))
            {
                record.add(e.setValue(newValue));
                record.add(e.getValue());
                record.add(map.get(key));
            }
            visited.add(record);
        }

        return Arrays.asList(multiset(visited), nextThrows(it));
    }

    static Object iterateRemoving(final Iterator<?> it, final int seed)
    {
        final List<Object> visited = new ArrayList<>();
        while (it.hasNext())
        {
            final Object o = it.next();
            visited.add(o);
            if (select(o, seed, 3))
            {
                it.remove();
            }
        }

        return Arrays.asList(multiset(visited), nextThrows(it));
    }

    static boolean nextThrows(final Iterator<?> it)
    {
        try
        {
            it.next();
            return false;
        }
        catch (final NoSuchElementException ex)
        {
            return true;
        }
    }

    static <K, V> void checkMap(
        final Map<K, V> sut,
        final List<OpSeed> seeds,
        final List<K> keys,
        final List<V> values,
        final boolean nullableValues,
        final boolean avoidAllocation)
    {
        final List<Oracle.Op<Map<K, V>, Map<K, V>>> ops = new ArrayList<>();
        for (final OpSeed seed : seeds)
        {
            ops.add(mapOp(seed, keys, values, avoidAllocation));
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) -> checkMapInvariants(actual, expected, keys, values));
    }

    /**
     * Maps of the same size which differ from the expected map in one way, to check equals returns false when it
     * should, plus a map with keys of a different type which cannot be looked up with the expected keys.
     *
     * @param expected map.
     * @param keys     domain.
     * @param values   domain.
     * @param <K>      key type.
     * @param <V>      value type.
     * @return maps to compare against.
     */
    static <K, V> List<Map<Object, Object>> nearMisses(
        final Map<K, V> expected, final List<K> keys, final List<V> values)
    {
        final List<Map<Object, Object>> others = new ArrayList<>();
        K absentKey = null;
        for (final K key : keys)
        {
            if (!expected.containsKey(key))
            {
                absentKey = key;
                break;
            }
        }

        for (final Map.Entry<K, V> e : expected.entrySet())
        {
            if (null != absentKey)
            {
                final Map<Object, Object> movedKey = new HashMap<>(expected);
                movedKey.remove(e.getKey());
                movedKey.put(absentKey, e.getValue());
                others.add(movedKey);
            }

            for (final V value : values)
            {
                if (!Objects.equals(value, e.getValue()))
                {
                    final Map<Object, Object> changedValue = new HashMap<>(expected);
                    changedValue.put(e.getKey(), value);
                    others.add(changedValue);
                    break;
                }
            }
        }

        // A TreeMap throws ClassCastException when looking up a key of another type
        final Map<Object, Object> stringKeys = new TreeMap<>();
        expected.forEach((key, value) -> stringKeys.put(String.valueOf(key), value));
        others.add(stringKeys);

        return others;
    }

    static <K, V> void checkMapInvariants(
        final Map<K, V> actual, final Map<K, V> expected, final List<K> keys, final List<V> values)
    {
        assertEquals(expected.size(), actual.size(), "size");
        assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
        assertEquals(multiset(copyEntries(expected.entrySet())), multiset(copyEntries(actual.entrySet())), "entries");
        assertEquals(multiset(expected.keySet()), multiset(actual.keySet()), "keys");
        assertEquals(multiset(expected.values()), multiset(actual.values()), "values");
        assertEquals(expected.size(), actual.keySet().size(), "keySet().size()");
        assertEquals(expected.size(), actual.values().size(), "values().size()");
        assertEquals(expected.size(), actual.entrySet().size(), "entrySet().size()");
        assertTrue(actual.equals(expected), "actual.equals(expected)");
        assertTrue(expected.equals(actual), "expected.equals(actual)");
        assertEquals(expected.hashCode(), actual.hashCode(), "hashCode");
        assertTrue(actual.keySet().equals(expected.keySet()), "actual.keySet().equals(expected.keySet())");
        assertTrue(expected.keySet().equals(actual.keySet()), "expected.keySet().equals(actual.keySet())");
        assertEquals(expected.keySet().hashCode(), actual.keySet().hashCode(), "keySet().hashCode()");
        assertEquals(expected.entrySet().hashCode(), actual.entrySet().hashCode(), "entrySet().hashCode()");

        for (final Map<Object, Object> other : nearMisses(expected, keys, values))
        {
            assertEquals(expected.equals(other), actual.equals(other), "actual.equals(" + other + ")");
            assertEquals(other.equals(expected), other.equals(actual), other + ".equals(actual)");
        }

        for (final K key : keys)
        {
            assertEquals(expected.get(key), actual.get(key), "get(" + key + ")");
            assertEquals(expected.containsKey(key), actual.containsKey(key), "containsKey(" + key + ")");
        }

        for (final V value : values)
        {
            assertEquals(expected.containsValue(value), actual.containsValue(value), "containsValue(" + value + ")");
        }
    }
}
