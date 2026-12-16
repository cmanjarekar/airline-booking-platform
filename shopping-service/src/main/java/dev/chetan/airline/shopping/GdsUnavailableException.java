package dev.chetan.airline.shopping;

class GdsUnavailableException extends RuntimeException {

    GdsUnavailableException(Throwable cause) {
        super("Flight availability cannot be checked at the moment", cause);
    }
}
