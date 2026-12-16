package dev.chetan.airline.order;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class Problem {

    private Problem() {
    }

    static ResponseStatusException of(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
