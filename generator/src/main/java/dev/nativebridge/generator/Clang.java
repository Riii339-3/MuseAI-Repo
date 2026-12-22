package dev.nativebridge.generator;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** An installed Clang, used to read C++ declarations. It need not be the compiler that builds the library. */
final class Clang {
    private static final int NEWEST = 30;
    private static final int OLDEST = 14;
    private static final int SHOWN_ERROR_LINES = 60;

    interface Reader {
        void read(JsonReader json) throws IOException;
    }

    private final String executable;
    private final List<String> arguments;

    private Clang(String executable, List<String> arguments) {
        this.executable = executable;
        this.arguments = arguments;
    }

    /** @param configured path or command, or null to search the usual places */
    static Clang find(String configured, List<String> arguments) {
        if (configured != null) {
            if (!works(configured)) {
                throw new IllegalStateException("cannot run '" + configured + " --version'. Check nativeBridge.nativeApi.clang.");
            }
            return new Clang(configured, arguments);
        }
        for (String candidate : candidates()) {
            if (works(candidate)) {
                return new Clang(candidate, arguments);
            }
        }
        throw new IllegalStateException("Clang is needed to read the classes marked with NB_NATIVE_CLASS, but was not found. "
                + "Install it (Windows: LLVM or the Visual Studio component \"C++ Clang tools\", macOS: xcode-select --install, "
                + "Linux: package clang), or set nativeBridge.nativeApi.clang to the path of clang++. "
                + "The library itself can still be built with another compiler.");
    }

    private static List<String> candidates() {
        List<String> out = new ArrayList<>(List.of("clang++"));
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")) {
            for (String variable : List.of("ProgramFiles", "ProgramFiles(x86)")) {
                String programs = System.getenv(variable);
                if (programs != null) {
                    out.add(programs + "\\LLVM\\bin\\clang++.exe");
                    for (Path version : children(Path.of(programs, "Microsoft Visual Studio"))) {
                        for (Path edition : children(version)) {
                            out.add(edition + "\\VC\\Tools\\Llvm\\x64\\bin\\clang++.exe");
                            out.add(edition + "\\VC\\Tools\\Llvm\\bin\\clang++.exe");
                        }
                    }
                }
            }
        } else {
            for (int version = NEWEST; version >= OLDEST; version--) {
                out.add("clang++-" + version); // Debian and Ubuntu
            }
            out.add("/opt/homebrew/opt/llvm/bin/clang++");
            out.add("/usr/local/opt/llvm/bin/clang++");
        }
        return out;
    }

    private static List<Path> children(Path folder) {
        List<Path> out = new ArrayList<>();
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder, Files::isDirectory)) {
                stream.forEach(out::add);
            } catch (IOException e) {
                return List.of();
            }
        }
        return out;
    }

    private static boolean works(String command) {
        if (command.contains(File.separator) && !new File(command).isFile()) {
            return false;
        }
        try {
            Process process = new ProcessBuilder(command, "--version").redirectErrorStream(true).start();
            process.getOutputStream().close();
            process.getInputStream().readAllBytes();
            return process.waitFor(1, TimeUnit.MINUTES) && process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Parses one file and hands the AST to the reader.
     *
     * @param filter only declarations whose qualified name contains this; null for the whole file
     */
    void ast(Path source, String filter, Path work, Reader reader) throws IOException {
        // Visual Studio's library insists on a recent Clang, which only matters for generating code.
        List<String> command = new ArrayList<>(List.of(executable, "-x", "c++", "-std=c++20", "-D_ALLOW_COMPILER_AND_STL_VERSION_MISMATCH"));
        command.addAll(arguments);
        // Bodies are not needed, and only half of the output is left without them.
        command.addAll(List.of("-w", "-fsyntax-only", "-Xclang", "-skip-function-bodies", "-Xclang", "-ast-dump=json"));
        if (filter != null) {
            command.addAll(List.of("-Xclang", "-ast-dump-filter=" + filter));
        }
        command.add(source.toString());
        Path errors = work.resolve("clang-errors.txt");
        Process process = new ProcessBuilder(command).redirectError(errors.toFile()).start();
        Exception failure = null;
        try (InputStream out = process.getInputStream()) {
            process.getOutputStream().close();
            try {
                reader.read(new JsonReader(out));
            } catch (IOException | RuntimeException e) {
                failure = e; // most likely because of broken code; Clang's own message is better
            }
            out.transferTo(java.io.OutputStream.nullOutputStream());
            int status = process.waitFor();
            if (status != 0) {
                throw new NativeApiException(List.of("Clang cannot read the native classes:\n" + messages(errors)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while running Clang", e);
        } finally {
            process.destroy();
        }
        if (failure instanceof IOException) {
            throw (IOException) failure;
        } else if (failure != null) {
            throw (RuntimeException) failure;
        }
    }

    private static String messages(Path file) throws IOException {
        List<String> lines = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().collect(java.util.stream.Collectors.toList());
        int shown = Math.min(lines.size(), SHOWN_ERROR_LINES);
        return String.join("\n", lines.subList(0, shown)) + (shown < lines.size() ? "\n..." : "");
    }

    @Override
    public String toString() {
        return executable;
    }
}
