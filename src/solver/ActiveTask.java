package solver;

import common.Task;

import java.util.concurrent.CompletableFuture;

/**
 * A task currently shown to the player. The worker thread waits on "answer" with a
 * timeout; the console thread completes it when the player types an answer.
 */
final class ActiveTask {

    final int number;          // short number shown to the player (#1, #2, ...)
    final Task task;
    final long startMillis = System.currentTimeMillis();
    final CompletableFuture<String> answer = new CompletableFuture<>();

    ActiveTask(int number, Task task) {
        this.number = number;
        this.task = task;
    }

    long secondsLeft() {
        long elapsed = (System.currentTimeMillis() - startMillis) / 1000;
        return Math.max(0, task.timeLimitSeconds() - elapsed);
    }
}
