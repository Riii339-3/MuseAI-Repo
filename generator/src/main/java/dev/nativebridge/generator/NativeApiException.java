package dev.nativebridge.generator;

import java.util.List;

/** Mistakes in the classes Java is supposed to use, or in how they are built. The message is meant for the author of that code. */
public final class NativeApiException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    NativeApiException(List<String> problems) {
        super(String.join("\n", problems));
    }
}
