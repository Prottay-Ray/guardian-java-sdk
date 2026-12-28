package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Runs tasks in the thread of the test when their time comes. Time only passes in {@link #pass}, so no test waits. */
final class ManualExecutor extends ScheduledThreadPoolExecutor {

    private final List<Task> tasks = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-28T12:00:00Z");

    ManualExecutor() {
        super(0);
    }

    Clock clock() {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
    }

    void pass(Duration time) {
        Instant end = now.plus(time);
        for (Optional<Task> next = next(end); next.isPresent(); next = next(end)) {
            Task task = next.get();
            now = task.at;
            tasks.remove(task);
            if (task.pause != null) {
                add(task.work, task.pause, task.pause);
            }
            task.run();
        }
        now = end;
    }

    private Optional<Task> next(Instant end) {
        tasks.removeIf(Task::isCancelled);
        return tasks.stream().filter(task -> !task.at.isAfter(end)).min(Comparator.comparing(task -> task.at));
    }

    @Override
    public ScheduledFuture<?> schedule(Runnable work, long delay, TimeUnit unit) {
        return add(work, Duration.of(delay, unit.toChronoUnit()), null);
    }

    @Override
    public ScheduledFuture<?> scheduleWithFixedDelay(Runnable work, long first, long pause, TimeUnit unit) {
        return add(work, Duration.of(first, unit.toChronoUnit()), Duration.of(pause, unit.toChronoUnit()));
    }

    private Task add(Runnable work, Duration delay, Duration pause) {
        Task task = new Task(work, now.plus(delay), pause);
        tasks.add(task);
        return task;
    }

    private static final class Task extends FutureTask<Void> implements ScheduledFuture<Void> {

        private final Runnable work;
        private final Instant at;
        private final Duration pause;

        private Task(Runnable work, Instant at, Duration pause) {
            super(work, null);
            this.work = work;
            this.at = at;
            this.pause = pause;
        }

        @Override
        public long getDelay(TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int compareTo(Delayed other) {
            throw new UnsupportedOperationException();
        }
    }
}
