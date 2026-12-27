package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LatestTaskTest {

    private final Queue<Runnable> worker = new ArrayDeque<>();
    private final List<String> results = new ArrayList<>();
    private final LatestTask tasks = new LatestTask(worker::add, Runnable::run);

    @Test
    void replacesTheWaitingTask() {
        submit("a");
        submit("b");
        submit("c");
        assertEquals(1, worker.size());
        worker.remove().run();
        assertEquals(List.of("c"), results);
    }

    @Test
    void runsATaskSubmittedDuringAnotherOne() {
        tasks.submit(() -> {
            submit("b");
            submit("c");
            return "a";
        }, results::add, e -> results.add(e.getMessage()));
        worker.remove().run();
        assertEquals(List.of("a", "c"), results);
        assertTrue(worker.isEmpty());
    }

    @Test
    void continuesAfterAFailure() {
        tasks.submit(() -> {
            throw new IllegalStateException("failed");
        }, _ -> results.add("unexpected"), e -> results.add(e.getMessage()));
        worker.remove().run();
        submit("next");
        worker.remove().run();
        assertEquals(List.of("failed", "next"), results);
    }

    private void submit(String result) {
        tasks.submit(() -> result, results::add, e -> results.add(e.getMessage()));
    }
}
