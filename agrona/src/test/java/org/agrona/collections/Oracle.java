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

import java.lang.reflect.InvocationTargetException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Minimal harness for test oracle based property tests: applies the same sequence of operations to a system under
 * test and to a trusted reference implementation, then checks results and observable state agree after every step.
 */
final class Oracle
{
    private Oracle()
    {
    }

    /**
     * A named operation to apply to both the system under test and the reference implementation.
     *
     * @param description     shown when jqwik reports a (shrunk) counterexample.
     * @param sutAction       to apply to the system under test.
     * @param referenceAction equivalent to apply to the reference. Return values of both actions are compared.
     * @param <S>             type of the system under test.
     * @param <R>             type of the reference.
     */
    record Op<S, R>(String description, Function<S, Object> sutAction, Function<R, Object> referenceAction)
    {
        public String toString()
        {
            return description;
        }
    }

    static <S extends R, R> Op<S, R> op(final String description, final Function<R, Object> action)
    {
        return new Op<>(description, action::apply, action);
    }

    static <S, R> Op<S, R> op(
        final String description, final Function<S, Object> sutAction, final Function<R, Object> referenceAction)
    {
        return new Op<>(description, sutAction, referenceAction);
    }

    /**
     * Run the operations against both implementations comparing results and invariants after each step.
     * <p>
     * If the system under test throws {@link UnsupportedOperationException} the operation is not applied to the
     * reference as the operation is deliberately not supported. Otherwise, if the reference throws then the system
     * under test must also throw (of any type), and if the reference returns then the system under test must return
     * an equal result.
     *
     * @param sut       system under test.
     * @param reference trusted implementation.
     * @param ops       to apply.
     * @param invariant to check after each step, called with (sut, reference).
     * @param <S>       type of the system under test.
     * @param <R>       type of the reference.
     */
    static <S, R> void run(
        final S sut, final R reference, final List<Op<S, R>> ops, final BiConsumer<S, R> invariant)
    {
        for (int i = 0; i < ops.size(); i++)
        {
            final Op<S, R> op = ops.get(i);
            final String context = "step " + i + " " + op + " in " + ops.subList(0, i + 1);

            Object sutResult = null;
            Throwable sutError = null;
            try
            {
                sutResult = op.sutAction().apply(sut);
            }
            catch (final UnsupportedOperationException ex)
            {
                continue;
            }
            catch (final Exception ex)
            {
                sutError = ex;
            }

            Object referenceResult = null;
            Exception referenceError = null;
            try
            {
                referenceResult = op.referenceAction().apply(reference);
            }
            catch (final Exception ex)
            {
                referenceError = ex;
            }

            if (null != referenceError)
            {
                if (null == sutError)
                {
                    throw new AssertionError(
                        context + ": expected exception " + referenceError + " but returned " + sutResult);
                }
            }
            else
            {
                if (null != sutError)
                {
                    throw new AssertionError(
                        context + ": unexpected exception, expected result " + referenceResult, sutError);
                }
                assertEquals(referenceResult, sutResult, context);
            }

            try
            {
                invariant.accept(sut, reference);
            }
            catch (final AssertionError ex)
            {
                throw new AssertionError(context + ": invariant violated: " + ex.getMessage(), ex);
            }
        }
    }

    /**
     * Count occurrences so that collections iterated in different orders can be compared, and duplicates detected.
     *
     * @param items to count.
     * @return counts of each item.
     */
    static Map<Object, Integer> multiset(final Iterable<?> items)
    {
        final Map<Object, Integer> counts = new HashMap<>();
        for (final Object item : items)
        {
            counts.merge(item, 1, Integer::sum);
        }
        return counts;
    }

    static Map<Object, Integer> multiset(final Object[] items)
    {
        return multiset(Arrays.asList(items));
    }

    /**
     * Copy entries as Agrona iterators may return flyweights.
     *
     * @param entries to copy.
     * @param <K>     key type.
     * @param <V>     value type.
     * @return the copied entries.
     */
    static <K, V> List<Map.Entry<K, V>> copyEntries(final Collection<Map.Entry<K, V>> entries)
    {
        final List<Map.Entry<K, V>> copies = new ArrayList<>();
        for (final Map.Entry<K, V> e : entries)
        {
            copies.add(new AbstractMap.SimpleImmutableEntry<>(e.getKey(), e.getValue()));
        }
        return copies;
    }

    static boolean select(final Object o, final int seed, final int modulus)
    {
        return Math.floorMod(Objects.hashCode(o) * 31 + seed, modulus) == 0;
    }

    // Calls compact() on an Agrona collection; it has no common interface so is found reflectively.
    static Object compact(final Object collection)
    {
        try
        {
            collection.getClass().getMethod("compact").invoke(collection);
            return null;
        }
        catch (final InvocationTargetException ex)
        {
            throw ex.getCause() instanceof RuntimeException ? (RuntimeException)ex.getCause() :
                new IllegalStateException(ex.getCause());
        }
        catch (final ReflectiveOperationException ex)
        {
            throw new AssertionError(collection.getClass() + " has no compact()", ex);
        }
    }
}
