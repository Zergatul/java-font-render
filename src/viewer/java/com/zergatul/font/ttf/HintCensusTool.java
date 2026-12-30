package com.zergatul.font.ttf;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Command that prints a {@link HintCensus} of font files. */
final class HintCensusTool {

    private static final String USAGE = """
            Usage: [--installed] [<font file or directory>...]
              --installed  all fonts in the Windows font directories
            Directories are searched for .ttf, .ttc, .otf and .otc files, including subdirectories.""";

    private HintCensusTool() {}

    static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        int status = run(List.of(args), System::getenv, out, err);
        if (status != 0) {
            System.exit(status);
        }
    }

    /**
     * Runs the command. Single files and faces that cannot be read are listed in the report.
     *
     * @param environment looks up environment variables, returning null for undefined ones
     * @return exit status, which is 0 if any face could be read, 1 if not and 2 for wrong arguments
     */
    static int run(List<String> args, UnaryOperator<String> environment, PrintStream out, PrintStream err) {
        HintCensus census = new HintCensus();
        Set<Path> files = new LinkedHashSet<>(); // counts a file once if it is given twice
        if (args.isEmpty()) {
            err.println(USAGE);
            return 2;
        }
        for (String arg : args) {
            if (arg.equals("--installed")) {
                files.addAll(InstalledFonts.list(InstalledFonts.directories(environment)));
            } else if (arg.startsWith("--")) {
                err.println("Unknown option " + arg + "\n" + USAGE);
                return 2;
            } else {
                try {
                    Path path = Path.of(arg).toAbsolutePath().normalize();
                    files.addAll(Files.isDirectory(path) ? findFonts(path, census) : List.of(path));
                } catch (InvalidPathException e) {
                    err.println("Invalid path: " + e.getMessage());
                    return 2;
                }
            }
        }
        for (Path file : files) {
            try {
                census.add(file.toString(), Files.readAllBytes(file));
            } catch (IOException e) {
                census.addProblem(file.toString(), "cannot be read: " + e);
            } catch (OutOfMemoryError _) {
                census.addProblem(file.toString(), "there is not enough memory to read it");
            }
        }
        out.print(census.report());
        out.flush();
        return census.readableFaces() > 0 ? 0 : 1;
    }

    private static List<Path> findFonts(Path directory, HintCensus census) {
        List<Path> fonts = new ArrayList<>();
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (InstalledFonts.isFont(file)) {
                        fonts.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    census.addProblem(file.toString(), "cannot be read: " + e);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path visited, IOException e) {
                    if (e != null) {
                        census.addProblem(visited.toString(), "cannot be listed completely: " + e);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            census.addProblem(directory.toString(), "cannot be listed: " + e);
        }
        fonts.sort(null);
        return fonts;
    }
}
