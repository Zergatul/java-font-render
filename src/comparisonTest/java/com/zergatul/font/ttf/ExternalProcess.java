package com.zergatul.font.ttf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs a program with UTF-8 input and output. Streams go through files, so neither side can block the other, no matter
 * how much they write.
 */
final class ExternalProcess {

    private ExternalProcess() {}

    /**
     * Returns the standard output of a successful program.
     *
     * @param directory existing directory for temporary files
     * @throws AssertionError if the program cannot be started, reports a failure or does not end in time. The message
     *                        includes the command and what the program wrote to the standard error stream.
     */
    static String run(List<String> command, String input, Path directory, Duration timeout) {
        try {
            Path stdin = Files.createTempFile(directory, "stdin", ".txt");
            Path stdout = Files.createTempFile(directory, "stdout", ".txt");
            Path stderr = Files.createTempFile(directory, "stderr", ".txt");
            Files.writeString(stdin, input);
            Process process;
            try {
                process = new ProcessBuilder(command).redirectInput(stdin.toFile())
                        .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
            } catch (IOException e) {
                throw new AssertionError("Cannot start " + describe(command), e);
            }
            boolean ended;
            try {
                ended = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for " + describe(command), e);
            } finally {
                stop(process);
            }
            if (!ended) {
                throw new AssertionError("No result after " + timeout.toMillis() + " ms from "
                        + describe(command) + errors(stderr));
            }
            if (process.exitValue() != 0) {
                throw new AssertionError("Exit code " + process.exitValue() + " from "
                        + describe(command) + errors(stderr));
            }
            String output = Files.readString(stdout); // fails if it is not valid UTF-8
            for (Path file : List.of(stdin, stdout, stderr)) { // kept after a failure
                Files.delete(file);
            }
            return output;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot exchange data with " + describe(command), e);
        }
    }

    /** Formats a command so that it can be pasted into a terminal, unless an argument contains quotes. */
    static String describe(List<String> command) {
        return String.join(" ", command.stream()
                .map(argument -> argument.matches("[\\w.,:=/\\\\+-]+") ? argument : '"' + argument + '"').toList());
    }

    private static void stop(Process process) {
        if (process.isAlive()) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly().onExit().orTimeout(5, TimeUnit.SECONDS).exceptionally(_ -> null).join();
        }
    }

    private static String errors(Path stderr) throws IOException {
        String text = new String(Files.readAllBytes(stderr), StandardCharsets.UTF_8).strip(); // in any encoding
        return text.isEmpty() ? " without an error message" : ":\n" + text;
    }
}
