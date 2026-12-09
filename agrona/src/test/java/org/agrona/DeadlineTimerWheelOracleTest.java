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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property based test of {@link DeadlineTimerWheel} against a map of live timers as a test oracle.
 * <p>
 * Checks that timers never expire before their deadline, always expire once the wheel has been polled past their
 * deadline, are not expired after being cancelled, and that counts, iteration and deadline lookup agree with the
 * live timers. Handlers schedule and cancel timers, and decline expiry, from within a poll.
 */
class DeadlineTimerWheelOracleTest
{
    record Step(int code, int a, int b, int seed)
    {
    }

    record WheelConfig(int ticksPerWheel, long tickResolution, int initialTickAllocation, long startTime)
    {
    }

    @Provide
    Arbitrary<WheelConfig> configs()
    {
        return Combinators.combine(
            Arbitraries.of(2, 4, 8),
            Arbitraries.of(1L, 2L, 8L),
            Arbitraries.of(1, 2, 4),
            Arbitraries.of(0L, 1000L, -50L))
            .as(WheelConfig::new);
    }

    @Provide
    Arbitrary<List<Step>> steps()
    {
        final Arbitrary<Integer> small = Arbitraries.integers().between(0, 63);
        return Combinators.combine(Arbitraries.integers().between(0, 9), small, small, small)
            .as(Step::new)
            .list().ofMinSize(1).ofMaxSize(100);
    }

    static final class Model
    {
        final Map<Long, Long> live = new HashMap<>();
        final List<String> history = new ArrayList<>();
        DeadlineTimerWheel wheel;

        void scheduled(final long timerId, final long deadline)
        {
            history.add("schedule " + deadline + " -> " + timerId);
            assertFalse(live.containsKey(timerId), "timerId reused while live: " + timerId + " " + history);
            live.put(timerId, deadline);
        }
    }

    static long deadlineFor(final long now, final int a, final long tickResolution, final int ticksPerWheel)
    {
        switch (a % 8)
        {
            case 0:
                return now;
            case 1:
                return now - 1 - a;
            case 2:
                // beyond a full revolution of the wheel
                return now + (long)ticksPerWheel * tickResolution * (1 + a % 3) + a % 5;
            default:
                return now + a;
        }
    }

    @Property(tries = 2000)
    @SuppressWarnings("MethodLength")
    void timerWheel(@ForAll("configs") final WheelConfig config, @ForAll("steps") final List<Step> steps)
    {
        final DeadlineTimerWheel wheel = new DeadlineTimerWheel(
            TimeUnit.NANOSECONDS,
            config.startTime(),
            config.tickResolution(),
            config.ticksPerWheel(),
            config.initialTickAllocation());
        final Model model = new Model();
        model.wheel = wheel;
        final long[] now = { config.startTime() };

        for (int i = 0; i < steps.size(); i++)
        {
            final Step step = steps.get(i);
            final String context = "step " + i + " " + step + " now=" + now[0] + " history=" + model.history;

            switch (step.code())
            {
                case 0:
                case 1:
                case 2:
                {
                    final long deadline = deadlineFor(
                        now[0], step.a(), config.tickResolution(), config.ticksPerWheel());
                    model.scheduled(wheel.scheduleTimer(deadline), deadline);
                    break;
                }
                case 3:
                {
                    final List<Long> ids = new ArrayList<>(model.live.keySet());
                    final long timerId = ids.isEmpty() || step.a() % 4 == 0 ?
                        step.a() : ids.get(step.b() % ids.size());
                    final boolean expected = model.live.containsKey(timerId);
                    model.history.add("cancel " + timerId);
                    assertEquals(expected, wheel.cancelTimer(timerId), "cancelTimer " + context);
                    model.live.remove(timerId);
                    break;
                }
                case 4:
                case 5:
                case 6:
                {
                    now[0] += step.a() % 6;
                    poll(wheel, model, now[0], step, context);
                    break;
                }
                case 7:
                    drain(wheel, model, now[0], context);
                    break;
                case 8:
                    now[0] += step.a() % 3 * config.tickResolution();
                    model.history.add("now " + now[0]);
                    break;
                default:
                    if (0 == step.seed() % 4)
                    {
                        model.history.add("clear");
                        wheel.clear();
                        model.live.clear();
                    }
                    break;
            }

            checkInvariants(wheel, model, context);
        }

        drain(wheel, model, now[0], "final drain " + model.history);
    }

    static void poll(
        final DeadlineTimerWheel wheel, final Model model, final long now, final Step step, final String context)
    {
        final int limit = 1 + step.b() % 4;
        final int[] calls = { 0 };
        final int[] declined = { 0 };
        model.history.add("poll(" + now + ", limit=" + limit + ")");
        final int expired = wheel.poll(now, (timeUnit, pollNow, timerId) ->
        {
            calls[0]++;
            final Long deadline = model.live.get(timerId);
            if (null == deadline)
            {
                fail("expired a timer which is not live: " + timerId + " " + context);
            }
            assertTrue(deadline <= now, "expired before deadline " + deadline + " " + context);

            final int action = (int)((timerId * 31 + step.seed() + calls[0]) % 5);
            if (0 == action)
            {
                declined[0]++;
                model.history.add("declined " + timerId);
                return false;
            }

            model.history.add("expired " + timerId);
            model.live.remove(timerId);
            if (1 == action)
            {
                // reschedule from the handler with a deadline already due
                final long newDeadline = now - step.a() % 3;
                model.scheduled(wheel.scheduleTimer(newDeadline), newDeadline);
            }
            else if (2 == action)
            {
                final long newDeadline = now + step.a() % 7;
                model.scheduled(wheel.scheduleTimer(newDeadline), newDeadline);
            }
            else if (3 == action && !model.live.isEmpty())
            {
                final long other = model.live.keySet().iterator().next();
                model.history.add("cancel from handler " + other);
                assertTrue(wheel.cancelTimer(other), "cancel from handler " + context);
                model.live.remove(other);
            }
            return true;
        }, limit);

        assertEquals(calls[0] - declined[0], expired, "poll result " + context);
        assertTrue(expired <= limit, "poll exceeded limit " + context);
    }

    // Poll until the wheel reaches the tick containing now, then no timer due by now may remain.
    static void drain(
        final DeadlineTimerWheel wheel,
        final Model model,
        final long now,
        final String context)
    {
        model.history.add("drain(" + now + ")");
        int polls = 0;
        // The wheel advances past a tick once now reaches its end, so poll until the current tick contains now and
        // then poll that tick once more.
        boolean finalPoll = false;
        while (!finalPoll)
        {
            finalPoll = wheel.currentTickTime() > now;
            if (++polls > 100_000)
            {
                fail("drain did not advance " + context);
            }
            wheel.poll(now, (timeUnit, pollNow, timerId) ->
            {
                final Long deadline = model.live.remove(timerId);
                if (null == deadline)
                {
                    fail("expired a timer which is not live: " + timerId + " " + context);
                }
                assertTrue(deadline <= now, "expired before deadline " + deadline + " " + context);
                model.history.add("expired " + timerId);
                return true;
            }, Integer.MAX_VALUE);
        }

        for (final Map.Entry<Long, Long> e : model.live.entrySet())
        {
            assertTrue(
                e.getValue() > now,
                "timer " + e.getKey() + " with deadline " + e.getValue() + " not expired by " + now +
                    " currentTickTime=" + wheel.currentTickTime() + " " + context);
        }
        checkInvariants(wheel, model, context);
    }

    static void checkInvariants(final DeadlineTimerWheel wheel, final Model model, final String context)
    {
        assertEquals(model.live.size(), wheel.timerCount(), "timerCount " + context);
        final Map<Long, Long> iterated = new HashMap<>();
        wheel.forEach((deadline, timerId) -> assertEquals(null, iterated.put(timerId, deadline), "dup " + context));
        assertEquals(model.live, iterated, "forEach " + context);
        for (final Map.Entry<Long, Long> e : model.live.entrySet())
        {
            assertEquals(e.getValue(), wheel.deadline(e.getKey()), "deadline(" + e.getKey() + ") " + context);
        }
    }
}
