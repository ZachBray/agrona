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
import net.jqwik.api.constraints.IntRange;
import org.agrona.collections.MapOracleTest.OpSeed;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

import static java.util.Objects.requireNonNull;
import static org.agrona.collections.MapOracleTest.INT_KEYS;
import static org.agrona.collections.MapOracleTest.STRING_VALUES;
import static org.agrona.collections.MapOracleTest.pick;
import static org.agrona.collections.MapOracleTest.withNull;
import static org.agrona.collections.Oracle.multiset;
import static org.agrona.collections.Oracle.op;
import static org.agrona.collections.Oracle.select;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based tests for caches and {@link BiInt2ObjectMap} using test oracles.
 */
class CacheOracleTest
{
    static final int OP_COUNT = 24;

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

    // ------------------------------------------------ Int2ObjectCache -------------------------------------------

    /**
     * Executable specification of {@link Int2ObjectCache} from its documentation: keys are hashed to a set of fixed
     * size, the newly inserted item becomes the youngest in the set, and the oldest is evicted if the set is full
     * unless replacing a matching key. Values removed, replaced or evicted are passed to the eviction consumer.
     * Methods other than put have the semantics of {@link Map}, put always returns null.
     */
    static final class CacheModel
    {
        final int setSize;
        final int mask;
        final List<List<Object[]>> sets = new ArrayList<>();
        final List<String> evicted;

        CacheModel(final int numSets, final int setSize, final List<String> evicted)
        {
            this.setSize = setSize;
            this.mask = numSets - 1;
            this.evicted = evicted;
            for (int i = 0; i < numSets; i++)
            {
                sets.add(new ArrayList<>());
            }
        }

        List<Object[]> set(final int key)
        {
            return sets.get(Hashing.hash(key, mask));
        }

        int indexOf(final List<Object[]> set, final int key)
        {
            for (int i = 0; i < set.size(); i++)
            {
                if ((int)set.get(i)[0] == key)
                {
                    return i;
                }
            }
            return -1;
        }

        String get(final int key)
        {
            final List<Object[]> set = set(key);
            final int index = indexOf(set, key);
            return -1 == index ? null : (String)set.get(index)[1];
        }

        String put(final int key, final String value)
        {
            requireNonNull(value);
            final List<Object[]> set = set(key);
            final int index = indexOf(set, key);
            String evictedValue = null;
            if (-1 != index)
            {
                evictedValue = (String)set.remove(index)[1];
            }
            else if (set.size() == setSize)
            {
                evictedValue = (String)set.remove(setSize - 1)[1];
            }
            set.add(0, new Object[]{ key, value });
            if (null != evictedValue)
            {
                evicted.add(evictedValue);
            }
            return null;
        }

        String remove(final int key)
        {
            final List<Object[]> set = set(key);
            final int index = indexOf(set, key);
            if (-1 == index)
            {
                return null;
            }
            final String value = (String)set.remove(index)[1];
            evicted.add(value);
            return value;
        }

        void clear()
        {
            for (final List<Object[]> set : sets)
            {
                for (final Object[] entry : set)
                {
                    evicted.add((String)entry[1]);
                }
                set.clear();
            }
        }

        List<List<Object>> entries()
        {
            final List<List<Object>> entries = new ArrayList<>();
            for (final List<Object[]> set : sets)
            {
                for (final Object[] entry : set)
                {
                    entries.add(Arrays.asList(entry));
                }
            }
            return entries;
        }

        Map<Integer, String> asMap()
        {
            final Map<Integer, String> map = new HashMap<>();
            for (final List<Object> entry : entries())
            {
                map.put((Integer)entry.get(0), (String)entry.get(1));
            }
            return map;
        }
    }

    /**
     * Adapts the model to the {@link Map} default method semantics built on get, put and remove.
     */
    static final class ModelMap
    {
        final CacheModel model;

        ModelMap(final CacheModel model)
        {
            this.model = model;
        }

        String putIfAbsent(final int key, final String value)
        {
            final String existing = model.get(key);
            if (null == existing)
            {
                model.put(key, value);
            }
            return existing;
        }

        boolean remove(final int key, final String value)
        {
            final String existing = model.get(key);
            if (null != existing && existing.equals(value))
            {
                model.remove(key);
                return true;
            }
            return false;
        }

        String replace(final int key, final String value)
        {
            final String existing = model.get(key);
            if (null != existing)
            {
                model.put(key, value);
            }
            return existing;
        }

        boolean replace(final int key, final String oldValue, final String newValue)
        {
            final String existing = model.get(key);
            if (null != existing && existing.equals(oldValue))
            {
                model.put(key, newValue);
                return true;
            }
            return false;
        }

        String computeIfAbsent(final int key, final String newValue)
        {
            final String existing = model.get(key);
            if (null != existing)
            {
                return existing;
            }
            if (null != newValue)
            {
                model.put(key, newValue);
            }
            return newValue;
        }

        String compute(final int key, final BiFunction<Integer, String, String> fn, final boolean ifPresent)
        {
            final String existing = model.get(key);
            if (ifPresent && null == existing)
            {
                return null;
            }
            final String newValue = fn.apply(key, existing);
            if (null != newValue)
            {
                model.put(key, newValue);
            }
            else if (null != existing)
            {
                model.remove(key);
            }
            return newValue;
        }

        String merge(final int key, final String value, final BiFunction<String, String, String> fn)
        {
            requireNonNull(value);
            final String existing = model.get(key);
            final String newValue = null == existing ? value : fn.apply(existing, value);
            if (null != newValue)
            {
                model.put(key, newValue);
            }
            else
            {
                model.remove(key);
            }
            return newValue;
        }
    }

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void int2ObjectCache(
        @ForAll @IntRange(min = 0, max = 3) final int numSetsShift,
        @ForAll @IntRange(min = 0, max = 2) final int setSizeShift,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final int numSets = 1 << numSetsShift;
        final int setSize = 1 << setSizeShift;
        final List<String> sutEvicted = new ArrayList<>();
        final List<String> modelEvicted = new ArrayList<>();
        final Int2ObjectCache<String> sut = new Int2ObjectCache<>(numSets, setSize, sutEvicted::add);
        final CacheModel model = new CacheModel(numSets, setSize, modelEvicted);
        final ModelMap modelMap = new ModelMap(model);
        final List<Integer> keys = INT_KEYS;
        // unique values so that eviction is attributable
        final List<String> values = new ArrayList<>(STRING_VALUES);
        for (int i = 0; i < 12; i++)
        {
            values.add("v" + i);
        }
        values.add(null);

        final List<Oracle.Op<Int2ObjectCache<String>, CacheModel>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final int k = keys.get(s.key() % keys.size());
            final String v = values.get(s.value() % values.size());
            final String v2 = values.get(s.value2() % values.size());
            final int seed = s.seed();

            switch (s.code())
            {
                case 0:
                case 1:
                case 2:
                case 3:
                    ops.add(op("put(" + k + ", " + v + ")", c -> c.put(k, v), m -> m.put(k, v)));
                    break;
                case 4:
                    ops.add(op("get(" + k + ")", c -> c.get(k), m -> m.get(k)));
                    break;
                case 5:
                case 6:
                    ops.add(op("remove(" + k + ")", c -> c.remove(k), m -> m.remove(k)));
                    break;
                case 7:
                    ops.add(op("remove(" + k + ", " + v + ")", c -> c.remove(k, v), m -> modelMap.remove(k, v)));
                    break;
                case 8:
                    ops.add(op(
                        "putIfAbsent(" + k + ", " + v + ")",
                        c -> c.putIfAbsent(k, v),
                        m -> modelMap.putIfAbsent(k, v)));
                    break;
                case 9:
                    ops.add(op("replace(" + k + ", " + v + ")", c -> c.replace(k, v), m -> modelMap.replace(k, v)));
                    break;
                case 10:
                    ops.add(op(
                        "replace(" + k + ", " + v + ", " + v2 + ")",
                        c -> c.replace(k, v, v2),
                        m -> modelMap.replace(k, v, v2)));
                    break;
                case 11:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        c -> c.computeIfAbsent(k, key -> pick(seed, null, v, v2)),
                        m -> modelMap.computeIfAbsent(k, pick(seed, null, v, v2))));
                    break;
                case 12:
                    ops.add(op(
                        "computeIfPresent(" + k + ", seed=" + seed + ")",
                        c -> c.computeIfPresent(k, (key, old) -> pick(seed, old, v, v2)),
                        m -> modelMap.compute(k, (key, old) -> pick(seed, old, v, v2), true)));
                    break;
                case 13:
                    ops.add(op(
                        "compute(" + k + ", seed=" + seed + ")",
                        c -> c.compute(k, (key, old) -> pick(seed, old, v, v2)),
                        m -> modelMap.compute(k, (key, old) -> pick(seed, old, v, v2), false)));
                    break;
                case 14:
                {
                    final BiFunction<String, String, String> fn = (a, b) -> pick(seed, a, b, v2);
                    ops.add(op(
                        "merge(" + k + ", " + v + ", seed=" + seed + ")",
                        c -> c.merge(k, v, fn),
                        m -> modelMap.merge(k, v, fn)));
                    break;
                }
                case 15:
                    ops.add(op(
                        "containsKey/containsValue/getOrDefault(" + k + ", " + v + ")",
                        c -> c.containsKey(k) + " " + c.containsValue(v) + " " + c.getOrDefault(k, "default"),
                        m -> (null != m.get(k)) + " " + (null != v && m.asMap().containsValue(v)) + " " +
                            (null != m.get(k) ? m.get(k) : "default")));
                    break;
                case 16:
                    ops.add(op("clear() if seed == 0", c ->
                    {
                        if (0 == seed % 4)
                        {
                            c.clear();
                        }
                        return null;
                    }, m ->
                    {
                        if (0 == seed % 4)
                        {
                            m.clear();
                        }
                        return null;
                    }));
                    break;
                case 17:
                {
                    final Map<Integer, String> other = new HashMap<>();
                    other.put(k, null == v ? "x" : v);
                    other.put(keys.get(s.value2() % keys.size()), null == v2 ? "y" : v2);
                    ops.add(op("putAll(" + other + ")", c ->
                    {
                        c.putAll(other);
                        return null;
                    }, m ->
                    {
                        other.forEach(m::put);
                        return null;
                    }));
                    break;
                }
                case 18:
                    ops.add(op(
                        "forEachInt / entry iteration / keys / values in order",
                        c ->
                        {
                            final List<List<Object>> each = new ArrayList<>();
                            c.forEachInt((key, value) -> each.add(Arrays.asList(key, value)));
                            final List<List<Object>> iterated = new ArrayList<>();
                            final Int2ObjectCache<String>.EntryIterator it = c.entrySet().iterator();
                            while (it.hasNext())
                            {
                                it.next();
                                iterated.add(Arrays.asList(it.getIntKey(), it.getValue()));
                            }
                            return each + " " + iterated + " " + new ArrayList<>(c.keySet()) + " " +
                                new ArrayList<>(c.values());
                        },
                        m ->
                        {
                            final List<List<Object>> entries = m.entries();
                            final List<Object> keyList = new ArrayList<>();
                            final List<Object> valueList = new ArrayList<>();
                            for (final List<Object> e : entries)
                            {
                                keyList.add(e.get(0));
                                valueList.add(e.get(1));
                            }
                            return entries + " " + entries + " " + keyList + " " + valueList;
                        }));
                    break;
                case 19:
                {
                    final String replacement = null == v ? "r" : v;
                    ops.add(op(
                        "replaceAllInt(seed=" + seed + ", " + replacement + ")",
                        c ->
                        {
                            c.replaceAllInt((key, old) -> select(key, seed, 2) ? replacement : old);
                            return null;
                        },
                        m ->
                        {
                            // replace in place keeping position, values replaced are not passed to the consumer
                            for (final List<Object[]> set : m.sets)
                            {
                                for (final Object[] entry : set)
                                {
                                    if (select(entry[0], seed, 2))
                                    {
                                        entry[1] = replacement;
                                    }
                                }
                            }
                            return null;
                        }));
                    break;
                }
                case 20:
                    ops.add(op(
                        "toString",
                        Object::toString,
                        m ->
                        {
                            final StringBuilder sb = new StringBuilder("{");
                            for (final List<Object> e : m.entries())
                            {
                                sb.append(sb.length() > 1 ? ", " : "").append(e.get(0)).append('=').append(e.get(1));
                            }
                            return sb.append('}').toString();
                        }));
                    break;
                default:
                    ops.add(op("get(" + k + ")", c -> c.get(k), m -> m.get(k)));
                    break;
            }
        }

        Oracle.run(sut, model, ops, (actual, expected) ->
        {
            final Map<Integer, String> expectedMap = expected.asMap();
            assertEquals(expectedMap.size(), actual.size(), "size");
            assertEquals(expectedMap.isEmpty(), actual.isEmpty(), "isEmpty");
            assertEquals(modelEvicted, sutEvicted, "evicted");
            assertTrue(actual.equals(expectedMap), "actual.equals(expected)");
            assertTrue(expectedMap.equals(actual), "expected.equals(actual)");
            assertEquals(expectedMap.hashCode(), actual.hashCode(), "hashCode");
            assertEquals(expected.entries().size(), actual.keySet().size(), "keySet().size()");
        });
    }

    // ------------------------------------------------ IntLruCache -----------------------------------------------

    @Property(tries = 1000)
    void intLruCache(
        @ForAll @IntRange(min = 1, max = 5) final int capacity,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final List<String> sutLog = new ArrayList<>();
        final List<String> modelLog = new ArrayList<>();
        final IntLruCache<String> sut = new IntLruCache<>(
            capacity, key -> factory(key, sutLog), value -> sutLog.add("close " + value));
        final LinkedHashMap<Integer, String> model = new LinkedHashMap<>(16, 0.75f, true);

        for (int i = 0; i < seeds.size(); i++)
        {
            final int key = seeds.get(i).key() % 10;
            final String context = "step " + i + " lookup " + key;

            final String actual = sut.lookup(key);
            String expected = model.get(key);
            if (null == expected)
            {
                expected = factory(key, modelLog);
                if (null != expected)
                {
                    if (model.size() == capacity)
                    {
                        final Iterator<Map.Entry<Integer, String>> it = model.entrySet().iterator();
                        modelLog.add("close " + it.next().getValue());
                        it.remove();
                    }
                    model.put(key, expected);
                }
            }

            assertEquals(expected, actual, context);
            assertEquals(modelLog, sutLog, context);
        }

        sut.close();
        final List<String> closed = new ArrayList<>(modelLog);
        model.values().forEach(value -> closed.add("close " + value));
        assertEquals(multiset(closed), multiset(sutLog), "close");
    }

    static String factory(final int key, final List<String> log)
    {
        if (7 == key)
        {
            return null;
        }
        final String value = key + "#" + log.size();
        log.add("create " + value);
        return value;
    }

    // ------------------------------------------------ BiInt2ObjectMap -------------------------------------------

    @Property(tries = 1000)
    void biInt2ObjectMap(
        @ForAll @IntRange(min = 0, max = 20) final int initialCapacity,
        @ForAll @IntRange(min = 0, max = 3) final int loadFactorIndex,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        checkBiInt2ObjectMap(
            new BiInt2ObjectMap<>(initialCapacity, MapOracleTest.LOAD_FACTORS[loadFactorIndex]), false, seeds);
    }

    @Property(tries = 1000)
    void biInt2NullableObjectMap(
        @ForAll @IntRange(min = 0, max = 20) final int initialCapacity,
        @ForAll @IntRange(min = 0, max = 3) final int loadFactorIndex,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        checkBiInt2ObjectMap(
            new BiInt2NullableObjectMap<>(initialCapacity, MapOracleTest.LOAD_FACTORS[loadFactorIndex]), true, seeds);
    }

    @SuppressWarnings("MethodLength")
    static void checkBiInt2ObjectMap(
        final BiInt2ObjectMap<String> sut, final boolean nullable, final List<OpSeed> seeds)
    {
        final List<Integer> parts = List.of(0, 1, 2, -1, 8, 64, Integer.MIN_VALUE, Integer.MAX_VALUE);
        final List<String> values = withNull(STRING_VALUES);

        final List<Oracle.Op<BiInt2ObjectMap<String>, Map<List<Integer>, String>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final int a = parts.get(s.key() % parts.size());
            final int b = parts.get((s.key() / parts.size()) % parts.size());
            final List<Integer> k = List.of(a, b);
            final String v = values.get(s.value() % values.size());
            final String v2 = values.get(s.value2() % values.size());
            final int seed = s.seed();

            switch (s.code() % 18)
            {
                case 0:
                case 1:
                case 2:
                    ops.add(op("put(" + k + ", " + v + ")", map -> map.put(a, b, v), map ->
                    {
                        requireNonNullUnless(v, nullable);
                        return map.put(k, v);
                    }));
                    break;
                case 3:
                    ops.add(op("get(" + k + ")", map -> map.get(a, b), map -> map.get(k)));
                    break;
                case 4:
                case 5:
                    ops.add(op("remove(" + k + ")", map -> map.remove(a, b), map -> map.remove(k)));
                    break;
                case 6:
                    ops.add(op("remove(" + k + ", " + v + ")", map -> map.remove(a, b, v), map -> map.remove(k, v)));
                    break;
                case 7:
                    ops.add(op(
                        "putIfAbsent(" + k + ", " + v + ")",
                        map -> map.putIfAbsent(a, b, v),
                        map ->
                        {
                            requireNonNullUnless(v, nullable);
                            return map.putIfAbsent(k, v);
                        }));
                    break;
                case 8:
                    ops.add(op("replace(" + k + ", " + v + ")", map -> map.replace(a, b, v), map ->
                    {
                        requireNonNullUnless(v, nullable);
                        return map.replace(k, v);
                    }));
                    break;
                case 9:
                    ops.add(op(
                        "replace(" + k + ", " + v + ", " + v2 + ")",
                        map -> map.replace(a, b, v, v2),
                        map ->
                        {
                            requireNonNullUnless(v2, nullable);
                            return map.replace(k, v, v2);
                        }));
                    break;
                case 10:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(a, b, (x, y) -> pick(seed, null, v, v2)),
                        map -> map.computeIfAbsent(k, key -> pick(seed, null, v, v2))));
                    break;
                case 11:
                    ops.add(op(
                        "computeIfPresent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfPresent(a, b, (x, y, old) -> pick(seed, old, v, v2)),
                        map -> map.computeIfPresent(k, (key, old) -> pick(seed, old, v, v2))));
                    break;
                case 12:
                    ops.add(op(
                        "compute(" + k + ", seed=" + seed + ")",
                        map -> map.compute(a, b, (x, y, old) -> pick(seed, old, v, v2)),
                        map -> map.compute(k, (key, old) -> pick(seed, old, v, v2))));
                    break;
                case 13:
                {
                    final BiFunction<String, String, String> fn = (x, y) -> pick(seed, x, y, v2);
                    ops.add(op(
                        "merge(" + k + ", " + v + ", seed=" + seed + ")",
                        map -> map.merge(a, b, v, fn),
                        map -> map.merge(k, v, fn)));
                    break;
                }
                case 14:
                    ops.add(op(
                        "containsKey/getOrDefault(" + k + ")",
                        map -> map.containsKey(a, b) + " " + map.getOrDefault(a, b, "default"),
                        map -> map.containsKey(k) + " " + map.getOrDefault(k, "default")));
                    break;
                case 15:
                    ops.add(op("compact()", map ->
                    {
                        map.compact();
                        return null;
                    }, map -> null));
                    break;
                case 16:
                    ops.add(op("clear() if seed == 0", map ->
                    {
                        if (0 == seed)
                        {
                            map.clear();
                        }
                        return null;
                    }, map ->
                    {
                        if (0 == seed)
                        {
                            map.clear();
                        }
                        return null;
                    }));
                    break;
                default:
                    ops.add(op("get(" + k + ")", map -> map.get(a, b), map -> map.get(k)));
                    break;
            }
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            final List<Object> entries = new ArrayList<>();
            actual.forEach((x, y, value) -> entries.add(Arrays.asList(List.of(x, y), value)));
            final List<Object> expectedEntries = new ArrayList<>();
            expected.forEach((key, value) -> expectedEntries.add(Arrays.asList(key, value)));
            assertEquals(multiset(expectedEntries), multiset(entries), "entries");
            final List<Object> values1 = new ArrayList<>();
            actual.forEach(values1::add);
            assertEquals(multiset(expected.values()), multiset(values1), "values");
            for (final int a : parts)
            {
                for (final int b : parts)
                {
                    assertEquals(expected.get(List.of(a, b)), actual.get(a, b), "get(" + a + ", " + b + ")");
                    assertEquals(
                        expected.containsKey(List.of(a, b)), actual.containsKey(a, b), "containsKey");
                }
            }
            final StringBuilder sb = new StringBuilder("{");
            actual.forEach((x, y, value) -> sb.append(sb.length() > 1 ? ", " : "")
                .append(x).append('_').append(y).append('=').append(value));
            assertEquals(sb.append('}').toString(), actual.toString(), "toString");
        });
    }

    static void requireNonNullUnless(final Object value, final boolean nullable)
    {
        if (!nullable)
        {
            Objects.requireNonNull(value);
        }
    }
}
