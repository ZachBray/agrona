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
import org.agrona.collections.MapOracleTest.Config;
import org.agrona.collections.MapOracleTest.OpSeed;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import static org.agrona.collections.MapOracleTest.INT_KEYS;
import static org.agrona.collections.MapOracleTest.INT_VALUES;
import static org.agrona.collections.MapOracleTest.OBJECT_KEYS;
import static org.agrona.collections.MapOracleTest.STRING_VALUES;
import static org.agrona.collections.MapOracleTest.checkMapInvariants;
import static org.agrona.collections.MapOracleTest.nextThrows;
import static org.agrona.collections.MapOracleTest.pick;
import static org.agrona.collections.MapOracleTest.withNull;
import static org.agrona.collections.MapOracleTest.without;
import static org.agrona.collections.Oracle.multiset;
import static org.agrona.collections.Oracle.op;
import static org.agrona.collections.Oracle.select;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property based tests which check the primitive specialised methods of maps against {@link HashMap} as a test oracle,
 * where the missing (or initial) value of the primitive map plays the role of {@code null}.
 */
class PrimitiveMapOracleTest
{
    static final int PRIMITIVE_OP_COUNT = 30;

    @Provide
    Arbitrary<Config> configs()
    {
        return new MapOracleTest().configs();
    }

    @Provide
    Arbitrary<Integer> missingInts()
    {
        return Arbitraries.of(-1, 0, 42, Integer.MIN_VALUE);
    }

    @Provide
    Arbitrary<List<OpSeed>> opSeeds()
    {
        final Arbitrary<Integer> index = Arbitraries.integers().between(0, 63);
        return Combinators.combine(
            Arbitraries.integers().between(0, PRIMITIVE_OP_COUNT - 1),
            index,
            index,
            index,
            Arbitraries.integers().between(0, 11))
            .as(OpSeed::new)
            .list().ofMinSize(1).ofMaxSize(120);
    }

    static int orMissing(final Integer value, final int missingValue)
    {
        return null == value ? missingValue : value;
    }

    static int pickInt(final int seed, final int old, final int given, final int other, final int missingValue)
    {
        switch (seed % 4)
        {
            case 0:
                return missingValue;
            case 1:
                return given;
            case 2:
                return other;
            default:
                return old;
        }
    }

    static void requireNotMissing(final int value, final int missingValue)
    {
        if (value == missingValue)
        {
            throw new IllegalArgumentException("missing value");
        }
    }

    static Integer valueOrNull(final int value, final int missingValue)
    {
        return value == missingValue ? null : value;
    }

    // ------------------------------------------- Int2IntHashMap -------------------------------------------------

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void int2IntHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int missingValue,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final Int2IntHashMap sut = new Int2IntHashMap(
            config.initialCapacity(), config.loadFactor(), missingValue, config.avoidAllocation());
        final List<Integer> keys = INT_KEYS;
        // values deliberately include the missing value to check it is rejected or treated as absent
        final List<Integer> values = INT_VALUES;
        final int m = missingValue;

        final List<Oracle.Op<Int2IntHashMap, Map<Integer, Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final int k = keys.get(s.key() % keys.size());
            final int v = values.get(s.value() % values.size());
            final int v2 = values.get(s.value2() % values.size());
            final int seed = s.seed();

            switch (s.code())
            {
                case 0:
                case 1:
                case 2:
                    ops.add(op("put(" + k + ", " + v + ")", map -> map.put(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.put(k, v), m);
                    }));
                    break;
                case 3:
                    ops.add(op("get(" + k + ")", map -> map.get(k), ref -> orMissing(ref.get(k), m)));
                    break;
                case 4:
                    ops.add(op(
                        "getOrDefault(" + k + ", " + v + ")",
                        map -> map.getOrDefault(k, v),
                        ref -> ref.getOrDefault(k, v)));
                    break;
                case 5:
                case 6:
                    ops.add(op("remove(" + k + ")", map -> map.remove(k), ref -> orMissing(ref.remove(k), m)));
                    break;
                case 7:
                    ops.add(op(
                        "remove(" + k + ", " + v + ")",
                        map -> map.remove(k, v),
                        ref -> v != m && ref.remove(k, v)));
                    break;
                case 8:
                    ops.add(op("putIfAbsent(" + k + ", " + v + ")", map -> map.putIfAbsent(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.putIfAbsent(k, v), m);
                    }));
                    break;
                case 9:
                    ops.add(op("replace(" + k + ", " + v + ")", map -> map.replace(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.replace(k, v), m);
                    }));
                    break;
                case 10:
                    ops.add(op(
                        "replace(" + k + ", " + v + ", " + v2 + ")",
                        map -> map.replace(k, v, v2),
                        ref ->
                        {
                            requireNotMissing(v2, m);
                            return v != m && ref.replace(k, v, v2);
                        }));
                    break;
                case 11:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(k, key -> pickInt(seed, m, v, v2, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null != existing)
                            {
                                return existing;
                            }
                            final int newValue = pickInt(seed, m, v, v2, m);
                            if (newValue != m)
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 12:
                    ops.add(op(
                        "computeIfPresent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfPresent(k, (key, old) -> pickInt(seed, old, v, v2, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null == existing)
                            {
                                return m;
                            }
                            final int newValue = pickInt(seed, existing, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 13:
                case 14:
                    ops.add(op(
                        "compute(" + k + ", seed=" + seed + ")",
                        map -> map.compute(k, (key, old) -> pickInt(seed, old, v, v2, m)),
                        ref ->
                        {
                            final int old = orMissing(ref.get(k), m);
                            final int newValue = pickInt(seed, old, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 15:
                case 16:
                    ops.add(op(
                        "merge(" + k + ", " + v + ", seed=" + seed + ")",
                        map -> map.merge(k, v, (old, given) -> pickInt(seed, old, given, v2, m)),
                        ref ->
                        {
                            requireNotMissing(v, m);
                            final Integer existing = ref.get(k);
                            final int newValue = null == existing ? v : pickInt(seed, existing, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 17:
                    ops.add(op(
                        "minValue/maxValue",
                        map -> map.minValue() + " " + map.maxValue(),
                        ref -> ref.isEmpty() ? m + " " + m :
                            Collections.min(ref.values()) + " " + Collections.max(ref.values())));
                    break;
                case 18:
                    ops.add(op(
                        "containsKey/Value(" + k + ", " + v + ")",
                        map -> map.containsKey(k) + " " + map.containsValue(v) + " " +
                            map.keySet().contains(k) + " " + map.values().contains(v),
                        ref -> ref.containsKey(k) + " " + ref.containsValue(v) + " " +
                            ref.containsKey(k) + " " + ref.containsValue(v)));
                    break;
                case 19:
                {
                    final int replacement = v != m ? v : (v2 != m ? v2 : m + 1);
                    ops.add(op(
                        "replaceAllInt(seed=" + seed + ", " + replacement + ")",
                        map ->
                        {
                            map.replaceAllInt((key, old) -> select(key, seed, 2) ? replacement : old);
                            return null;
                        },
                        ref ->
                        {
                            ref.replaceAll((key, old) -> select(key, seed, 2) ? replacement : old);
                            return null;
                        }));
                    break;
                }
                case 20:
                    ops.add(op(
                        "forEachInt",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            map.forEachInt((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        },
                        ref ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            ref.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        }));
                    break;
                case 21:
                    ops.add(op(
                        "keyIterator.nextValue remove(seed=" + seed + ")",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            final Int2IntHashMap.KeyIterator it = map.keySet().iterator();
                            while (it.hasNext())
                            {
                                final int key = it.nextValue();
                                visited.add(key);
                                if (select(key, seed, 3))
                                {
                                    it.remove();
                                }
                            }
                            return Arrays.asList(multiset(visited), nextThrows(it));
                        },
                        ref -> MapOracleTest.iterateRemoving(ref.keySet().iterator(), seed)));
                    break;
                case 22:
                    ops.add(op(
                        "valueIterator.nextValue remove(seed=" + seed + ")",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            final Int2IntHashMap.ValueIterator it = map.values().iterator();
                            while (it.hasNext())
                            {
                                final int value = it.nextValue();
                                visited.add(value);
                                if (select(value, seed, 3))
                                {
                                    it.remove();
                                }
                            }
                            return Arrays.asList(multiset(visited), nextThrows(it));
                        },
                        ref -> MapOracleTest.iterateRemoving(ref.values().iterator(), seed)));
                    break;
                case 23:
                case 24:
                {
                    // setValue of the missing value part way through iteration would throw after an order dependent
                    // number of changes, so use a valid value.
                    final int newValue = v != m ? v : (v2 != m ? v2 : m + 1);
                    ops.add(op(
                        "entryIterator primitive(seed=" + seed + ", " + newValue + ")",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            final Int2IntHashMap.EntryIterator it = map.entrySet().iterator();
                            while (it.hasNext())
                            {
                                it.next();
                                final int key = it.getIntKey();
                                final int value = it.getIntValue();
                                final List<Object> record = new ArrayList<>(Arrays.asList(key, value));
                                if (select(key, seed, 3))
                                {
                                    it.remove();
                                    record.add("removed");
                                }
                                else if (select(key, seed + 1, 3))
                                {
                                    record.add(it.setValue(newValue));
                                    record.add(it.getIntValue());
                                }
                                visited.add(record);
                            }
                            return Arrays.asList(multiset(visited), nextThrows(it));
                        },
                        ref ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            final var it = ref.entrySet().iterator();
                            while (it.hasNext())
                            {
                                final Map.Entry<Integer, Integer> e = it.next();
                                final int key = e.getKey();
                                final List<Object> record = new ArrayList<>(Arrays.asList(key, e.getValue()));
                                if (select(key, seed, 3))
                                {
                                    it.remove();
                                    record.add("removed");
                                }
                                else if (select(key, seed + 1, 3))
                                {
                                    record.add(e.setValue(newValue));
                                    record.add(e.getValue());
                                }
                                visited.add(record);
                            }
                            return Arrays.asList(multiset(visited), nextThrows(it));
                        }));
                    break;
                }
                case 25:
                    ops.add(op(
                        "keySet().removeIfInt / values().removeIfInt / entrySet().removeIfInt(seed=" + seed + ")",
                        map -> switch (seed % 3)
                        {
                            case 0 -> map.keySet().removeIfInt(key -> select(key, seed, 3));
                            case 1 -> map.values().removeIfInt(value -> select(value, seed, 3));
                            default -> map.entrySet().removeIfInt((key, value) -> select(key, seed, 3));
                        },
                        ref -> switch (seed % 3)
                        {
                            case 0 -> ref.keySet().removeIf(key -> select(key, seed, 3));
                            case 1 -> ref.values().removeIf(value -> select(value, seed, 3));
                            default -> ref.entrySet().removeIf(e -> select(e.getKey(), seed, 3));
                        }));
                    break;
                case 26:
                {
                    final int k2 = keys.get(s.value2() % keys.size());
                    ops.add(op(
                        "putAll(Int2IntHashMap{" + k + "=" + v + ", " + k2 + "=" + v2 + "})",
                        map ->
                        {
                            final Int2IntHashMap other = new Int2IntHashMap(m);
                            other.put(k, v);
                            other.put(k2, v2);
                            map.putAll(other);
                            return null;
                        },
                        ref ->
                        {
                            requireNotMissing(v, m);
                            requireNotMissing(v2, m);
                            ref.put(k, v);
                            ref.put(k2, v2);
                            return null;
                        }));
                    break;
                }
                case 27:
                    ops.add(op("compact()", map ->
                    {
                        map.compact();
                        return null;
                    }, ref -> null));
                    break;
                case 28:
                    ops.add(op(
                        "copy constructor equals",
                        map -> new Int2IntHashMap(map).equals(map) && map.equals(new Int2IntHashMap(map)) &&
                            new Int2IntHashMap(map).equals(new HashMap<>(map)),
                        ref -> true));
                    break;
                default:
                {
                    // compare against an Int2IntHashMap with a different missing value holding the same entries
                    final int otherMissing = v;
                    ops.add(op(
                        "equals Int2IntHashMap(missingValue=" + otherMissing + ")",
                        map ->
                        {
                            if (map.containsValue(otherMissing))
                            {
                                return "skip";
                            }
                            final Int2IntHashMap other = new Int2IntHashMap(otherMissing);
                            other.putAll((Map<Integer, Integer>)map);
                            return other.equals(map) + " " + map.equals(other) + " " +
                                (other.hashCode() == map.hashCode());
                        },
                        ref -> ref.containsValue(otherMissing) ? "skip" : "true true true"));
                    break;
                }
            }
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) ->
        {
            checkMapInvariants(actual, expected, keys, without(values, m));
            for (final int key : keys)
            {
                assertEquals(orMissing(expected.get(key), m), actual.get(key), "get(int " + key + ")");
            }
        });
    }

    // ------------------------------------------- Object2IntHashMap ----------------------------------------------

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void object2IntHashMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int missingValue,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final Object2IntHashMap<BadHashKey> sut = new Object2IntHashMap<>(
            config.initialCapacity(), config.loadFactor(), missingValue, config.avoidAllocation());
        final List<BadHashKey> keys = OBJECT_KEYS;
        final List<Integer> values = INT_VALUES;
        final int m = missingValue;

        final List<Oracle.Op<Object2IntHashMap<BadHashKey>, Map<BadHashKey, Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final BadHashKey k = keys.get(s.key() % keys.size());
            final int v = values.get(s.value() % values.size());
            final int v2 = values.get(s.value2() % values.size());
            final int seed = s.seed();

            switch (s.code() % 16)
            {
                case 0:
                case 1:
                case 2:
                    ops.add(op("put(" + k + ", " + v + ")", map -> map.put(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.put(k, v), m);
                    }));
                    break;
                case 3:
                    ops.add(op("getValue(" + k + ")", map -> map.getValue(k), ref -> orMissing(ref.get(k), m)));
                    break;
                case 4:
                case 5:
                    ops.add(op("removeKey(" + k + ")", map -> map.removeKey(k), ref -> orMissing(ref.remove(k), m)));
                    break;
                case 6:
                    ops.add(op(
                        "remove(" + k + ", int " + v + ")",
                        map -> map.remove(k, v),
                        ref -> v != m && ref.remove(k, v)));
                    break;
                case 7:
                    ops.add(op("putIfAbsent(" + k + ", " + v + ")", map -> map.putIfAbsent(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.putIfAbsent(k, v), m);
                    }));
                    break;
                case 8:
                    ops.add(op("replace(" + k + ", " + v + ")", map -> map.replace(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.replace(k, v), m);
                    }));
                    break;
                case 9:
                    ops.add(op(
                        "replace(" + k + ", " + v + ", " + v2 + ")",
                        map -> map.replace(k, v, v2),
                        ref ->
                        {
                            requireNotMissing(v2, m);
                            return v != m && ref.replace(k, v, v2);
                        }));
                    break;
                case 10:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(
                            k, (ToIntFunction<BadHashKey>)key -> pickInt(seed, m, v, v2, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null != existing)
                            {
                                return existing;
                            }
                            final int newValue = pickInt(seed, m, v, v2, m);
                            if (newValue != m)
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 11:
                    ops.add(op(
                        "computeIfPresent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfPresent(
                            k, (ObjectIntToIntFunction<BadHashKey>)(key, old) -> pickInt(seed, old, v, v2, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null == existing)
                            {
                                return m;
                            }
                            final int newValue = pickInt(seed, existing, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 12:
                    ops.add(op(
                        "compute(" + k + ", seed=" + seed + ")",
                        map -> map.compute(
                            k, (ObjectIntToIntFunction<BadHashKey>)(key, old) -> pickInt(seed, old, v, v2, m)),
                        ref ->
                        {
                            final int old = orMissing(ref.get(k), m);
                            final int newValue = pickInt(seed, old, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 13:
                    ops.add(op(
                        "merge(" + k + ", " + v + ", seed=" + seed + ")",
                        map -> map.merge(k, v, (old, given) -> pickInt(seed, old, given, v2, m)),
                        ref ->
                        {
                            requireNotMissing(v, m);
                            final Integer existing = ref.get(k);
                            final int newValue = null == existing ? v : pickInt(seed, existing, v, v2, m);
                            if (newValue == m)
                            {
                                ref.remove(k);
                            }
                            else
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 14:
                {
                    final int replacement = v != m ? v : (v2 != m ? v2 : m + 1);
                    ops.add(op(
                        "replaceAllInt(seed=" + seed + ", " + replacement + ")",
                        map ->
                        {
                            map.replaceAllInt((key, old) -> select(key, seed, 2) ? replacement : old);
                            return null;
                        },
                        ref ->
                        {
                            ref.replaceAll((key, old) -> select(key, seed, 2) ? replacement : old);
                            return null;
                        }));
                    break;
                }
                default:
                    ops.add(op(
                        "containsValue(int " + v + ") / getOrDefault",
                        map -> map.containsValue(v) + " " + map.getOrDefault(k, v),
                        ref -> (v != m && ref.containsValue(v)) + " " + ref.getOrDefault(k, v)));
                    break;
            }
        }

        Oracle.run(sut, new HashMap<>(), ops,
            (actual, expected) -> checkMapInvariants(actual, expected, keys, without(values, m)));
    }

    // ------------------------------------------- Int2ObjectHashMap ----------------------------------------------

    @Property(tries = 1000)
    void int2ObjectHashMap(@ForAll("configs") final Config config, @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        checkInt2ObjectPrimitives(
            new Int2ObjectHashMap<>(config.initialCapacity(), config.loadFactor(), config.avoidAllocation()),
            seeds,
            STRING_VALUES);
    }

    @Property(tries = 1000)
    void int2NullableObjectHashMap(
        @ForAll("configs") final Config config, @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        checkInt2ObjectPrimitives(
            new Int2NullableObjectHashMap<>(config.initialCapacity(), config.loadFactor(), config.avoidAllocation()),
            seeds,
            withNull(STRING_VALUES));
    }

    @SuppressWarnings("MethodLength")
    static void checkInt2ObjectPrimitives(
        final Int2ObjectHashMap<String> sut, final List<OpSeed> seeds, final List<String> values)
    {
        final List<Integer> keys = INT_KEYS;
        final List<Oracle.Op<Int2ObjectHashMap<String>, Map<Integer, String>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final int k = keys.get(s.key() % keys.size());
            final String v = values.get(s.value() % values.size());
            final String v2 = values.get(s.value2() % values.size());
            final int seed = s.seed();

            switch (s.code() % 16)
            {
                case 0:
                case 1:
                case 2:
                    ops.add(op("put(int " + k + ", " + v + ")", map -> map.put(k, v), ref ->
                    {
                        if (null == v && !(sut instanceof Int2NullableObjectHashMap))
                        {
                            throw new NullPointerException();
                        }
                        return ref.put(k, v);
                    }));
                    break;
                case 3:
                    ops.add(op("get(int " + k + ")", map -> map.get(k), ref -> ref.get(k)));
                    break;
                case 4:
                case 5:
                    ops.add(op("remove(int " + k + ")", map -> map.remove(k), ref -> ref.remove(k)));
                    break;
                case 6:
                    ops.add(op(
                        "remove(int " + k + ", " + v + ")", map -> map.remove(k, v), ref -> ref.remove(k, v)));
                    break;
                case 7:
                    ops.add(op(
                        "putIfAbsent(int " + k + ", " + v + ")",
                        map -> map.putIfAbsent(k, v),
                        ref -> ref.putIfAbsent(k, v)));
                    break;
                case 8:
                    ops.add(op(
                        "replace(int " + k + ", " + v + ")", map -> map.replace(k, v), ref -> ref.replace(k, v)));
                    break;
                case 9:
                    ops.add(op(
                        "replace(int " + k + ", " + v + ", " + v2 + ")",
                        map -> map.replace(k, v, v2),
                        ref -> ref.replace(k, v, v2)));
                    break;
                case 10:
                    ops.add(op(
                        "computeIfAbsent(int " + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(k, key -> pick(seed, null, v, v2)),
                        ref -> ref.computeIfAbsent(k, key -> pick(seed, null, v, v2))));
                    break;
                case 11:
                    ops.add(op(
                        "computeIfPresent(int " + k + ", seed=" + seed + ")",
                        map -> map.computeIfPresent(k, (key, old) -> pick(seed, old, v, v2)),
                        ref -> ref.computeIfPresent(k, (key, old) -> pick(seed, old, v, v2))));
                    break;
                case 12:
                    ops.add(op(
                        "compute(int " + k + ", seed=" + seed + ")",
                        map -> map.compute(k, (key, old) -> pick(seed, old, v, v2)),
                        ref -> ref.compute(k, (key, old) -> pick(seed, old, v, v2))));
                    break;
                case 13:
                {
                    final BiFunction<String, String, String> fn = (a, b) -> pick(seed, a, b, v2);
                    ops.add(op(
                        "merge(int " + k + ", " + v + ", seed=" + seed + ")",
                        map -> map.merge(k, v, fn),
                        ref -> ref.merge(k, v, fn)));
                    break;
                }
                case 14:
                    ops.add(op(
                        "getOrDefault/containsKey(int " + k + ", " + v + ")",
                        map -> map.getOrDefault(k, v) + " " + map.containsKey(k) + " " + map.keySet().contains(k),
                        ref -> ref.getOrDefault(k, v) + " " + ref.containsKey(k) + " " + ref.containsKey(k)));
                    break;
                default:
                {
                    final Function<String, String> replacement = old -> null == v ? v2 : v;
                    ops.add(op(
                        "replaceAllInt(seed=" + seed + ")",
                        map ->
                        {
                            map.replaceAllInt((key, old) -> select(key, seed, 2) ? replacement.apply(old) : old);
                            return null;
                        },
                        ref ->
                        {
                            ref.replaceAll((key, old) -> select(key, seed, 2) ? replacement.apply(old) : old);
                            return null;
                        }));
                    break;
                }
            }
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) -> checkMapInvariants(actual, expected, keys, values));
    }

    // ------------------------------------------- Counter maps ---------------------------------------------------

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void int2IntCounterMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int initialValue,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final Int2IntCounterMap sut = new Int2IntCounterMap(
            config.initialCapacity(), config.loadFactor(), initialValue);
        final List<Integer> keys = INT_KEYS;
        final List<Integer> values = INT_VALUES;
        final int m = initialValue;

        final List<Oracle.Op<Int2IntCounterMap, Map<Integer, Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final int k = keys.get(s.key() % keys.size());
            final int v = values.get(s.value() % values.size());
            final int delta = s.value2() % 3 - 1;
            final int seed = s.seed();

            switch (s.code() % 13)
            {
                case 0:
                case 1:
                    ops.add(op("put(" + k + ", " + v + ")", map -> map.put(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.put(k, v), m);
                    }));
                    break;
                case 2:
                case 3:
                    ops.add(op("addAndGet(" + k + ", " + delta + ")", map -> map.addAndGet(k, delta),
                        ref -> counterAdd(ref, k, delta, m)[1]));
                    break;
                case 4:
                case 5:
                    ops.add(op("getAndAdd(" + k + ", " + delta + ")", map -> map.getAndAdd(k, delta),
                        ref -> counterAdd(ref, k, delta, m)[0]));
                    break;
                case 6:
                    ops.add(op("incrementAndGet(" + k + ")", map -> map.incrementAndGet(k),
                        ref -> counterAdd(ref, k, 1, m)[1]));
                    break;
                case 7:
                    ops.add(op("getAndDecrement(" + k + ")", map -> map.getAndDecrement(k),
                        ref -> counterAdd(ref, k, -1, m)[0]));
                    break;
                case 8:
                    ops.add(op("remove(" + k + ")", map -> map.remove(k), ref -> orMissing(ref.remove(k), m)));
                    break;
                case 9:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(k, key -> pickInt(seed, m, v, v + 1, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null != existing)
                            {
                                return existing;
                            }
                            final int newValue = pickInt(seed, m, v, v + 1, m);
                            if (newValue != m)
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 10:
                    ops.add(op(
                        "minValue/maxValue",
                        map -> map.minValue() + " " + map.maxValue(),
                        ref -> ref.isEmpty() ? m + " " + m :
                            Collections.min(ref.values()) + " " + Collections.max(ref.values())));
                    break;
                case 11:
                    ops.add(op("compact()", map -> Oracle.compact(map), ref -> null));
                    break;
                default:
                    ops.add(op(
                        "forEach",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            map.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        },
                        ref ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            ref.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        }));
                    break;
            }
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            for (final int key : keys)
            {
                assertEquals(orMissing(expected.get(key), m), actual.get(key), "get(" + key + ")");
                assertEquals(expected.containsKey(key), actual.containsKey(key), "containsKey(" + key + ")");
            }
            for (final int value : values)
            {
                assertEquals(
                    value != m && expected.containsValue(value), actual.containsValue(value), "containsValue");
            }
            assertTrue(actual.toString().length() > 1, "toString");
        });
    }

    @Property(tries = 1000)
    @SuppressWarnings("MethodLength")
    void object2IntCounterMap(
        @ForAll("configs") final Config config,
        @ForAll("missingInts") final int initialValue,
        @ForAll("opSeeds") final List<OpSeed> seeds)
    {
        final Object2IntCounterMap<BadHashKey> sut = new Object2IntCounterMap<>(
            config.initialCapacity(), config.loadFactor(), initialValue);
        final List<BadHashKey> keys = OBJECT_KEYS;
        final List<Integer> values = INT_VALUES;
        final int m = initialValue;

        final List<Oracle.Op<Object2IntCounterMap<BadHashKey>, Map<BadHashKey, Integer>>> ops = new ArrayList<>();
        for (final OpSeed s : seeds)
        {
            final BadHashKey k = keys.get(s.key() % keys.size());
            final int v = values.get(s.value() % values.size());
            final int delta = s.value2() % 3 - 1;
            final int seed = s.seed();

            switch (s.code() % 11)
            {
                case 0:
                case 1:
                    ops.add(op("put(" + k + ", " + v + ")", map -> map.put(k, v), ref ->
                    {
                        requireNotMissing(v, m);
                        return orMissing(ref.put(k, v), m);
                    }));
                    break;
                case 2:
                case 3:
                    ops.add(op("addAndGet(" + k + ", " + delta + ")", map -> map.addAndGet(k, delta),
                        ref -> counterAdd(ref, k, delta, m)[1]));
                    break;
                case 4:
                case 5:
                    ops.add(op("getAndAdd(" + k + ", " + delta + ")", map -> map.getAndAdd(k, delta),
                        ref -> counterAdd(ref, k, delta, m)[0]));
                    break;
                case 6:
                    ops.add(op("remove(" + k + ")", map -> map.remove(k), ref -> orMissing(ref.remove(k), m)));
                    break;
                case 7:
                    ops.add(op(
                        "computeIfAbsent(" + k + ", seed=" + seed + ")",
                        map -> map.computeIfAbsent(k, key -> pickInt(seed, m, v, v + 1, m)),
                        ref ->
                        {
                            final Integer existing = ref.get(k);
                            if (null != existing)
                            {
                                return existing;
                            }
                            final int newValue = pickInt(seed, m, v, v + 1, m);
                            if (newValue != m)
                            {
                                ref.put(k, newValue);
                            }
                            return newValue;
                        }));
                    break;
                case 8:
                    ops.add(op(
                        "minValue/maxValue",
                        map -> map.minValue() + " " + map.maxValue(),
                        ref -> ref.isEmpty() ? m + " " + m :
                            Collections.min(ref.values()) + " " + Collections.max(ref.values())));
                    break;
                case 9:
                    ops.add(op("compact()", map -> Oracle.compact(map), ref -> null));
                    break;
                default:
                    ops.add(op(
                        "forEach",
                        map ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            map.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        },
                        ref ->
                        {
                            final List<Object> visited = new ArrayList<>();
                            ref.forEach((key, value) -> visited.add(Arrays.asList(key, value)));
                            return multiset(visited);
                        }));
                    break;
            }
        }

        Oracle.run(sut, new HashMap<>(), ops, (actual, expected) ->
        {
            assertEquals(expected.size(), actual.size(), "size");
            assertEquals(expected.isEmpty(), actual.isEmpty(), "isEmpty");
            for (final BadHashKey key : keys)
            {
                assertEquals(orMissing(expected.get(key), m), actual.get(key), "get(" + key + ")");
                assertEquals(expected.containsKey(key), actual.containsKey(key), "containsKey(" + key + ")");
            }
            for (final int value : values)
            {
                assertEquals(
                    value != m && expected.containsValue(value), actual.containsValue(value), "containsValue");
            }
        });
    }

    // Reference counter add where a counter at the initial value is absent, returns {old, new}.
    static <K> int[] counterAdd(final Map<K, Integer> ref, final K key, final int delta, final int initialValue)
    {
        final int old = orMissing(ref.get(key), initialValue);
        final int newValue = old + delta;
        if (newValue == initialValue)
        {
            ref.remove(key);
        }
        else
        {
            ref.put(key, newValue);
        }
        return new int[]{ old, newValue };
    }
}
