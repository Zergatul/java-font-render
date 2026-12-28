package com.zergatul.font.ttf;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Runs one task at a time and keeps only the latest of those waiting, so that dragging a slider does not build up a
 * queue. Every finished task reports its result, in the order of submission.
 */
final class LatestTask {

    private final Executor worker;
    private final Executor delivery;
    private Runnable pending;
    private boolean running;

    /**
     * @param worker   runs the tasks
     * @param delivery runs the callbacks
     */
    LatestTask(Executor worker, Executor delivery) {
        this.worker = worker;
        this.delivery = delivery;
    }

    <T> void submit(Callable<T> task, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        boolean start;
        synchronized (this) {
            pending = () -> execute(task, onSuccess, onFailure);
            start = !running;
            running = true;
        }
        if (start) {
            worker.execute(this::drain);
        }
    }

    /**
     * Runs a task whose result can become useless in the meantime, for example because another font was opened.
     *
     * @param isCurrent called right before one of the callbacks, which are skipped if it returns false
     */
    <T> void submit(
            BooleanSupplier isCurrent, Callable<T> task, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        submit(task, result -> {
            if (isCurrent.getAsBoolean()) {
                onSuccess.accept(result);
            }
        }, e -> {
            if (isCurrent.getAsBoolean()) {
                onFailure.accept(e);
            }
        });
    }

    private void drain() {
        while (true) {
            Runnable next;
            synchronized (this) {
                next = pending;
                pending = null;
                if (next == null) {
                    running = false;
                    return;
                }
            }
            next.run();
        }
    }

    private <T> void execute(Callable<T> task, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        T result;
        try {
            result = task.call();
        } catch (Exception | OutOfMemoryError e) { // A huge file should not end the viewer.
            delivery.execute(() -> onFailure.accept(e));
            return;
        }
        delivery.execute(() -> onSuccess.accept(result));
    }
}
