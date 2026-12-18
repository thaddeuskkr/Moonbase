package dev.tkkr.moonbase.velocity.service;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

public final class AsyncFailures {
    private AsyncFailures() {
    }

    public static Throwable unwrap(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException)
                && error.getCause() != null) {
            error = error.getCause();
        }
        return error;
    }
}
