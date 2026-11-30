package dev.stephenraj.http;

import java.io.IOException;

/** A protocol-level error that maps to an HTTP status code. */
public final class HttpException extends IOException {
    private static final long serialVersionUID = 1L;
    private final int status;

    public HttpException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
}
