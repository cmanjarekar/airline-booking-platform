package dev.chetan.airline.order;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

record Passenger(@NotBlank @Size(max = 60) String givenName, @NotBlank @Size(max = 60) String surname) {

    String fullName() {
        return givenName + " " + surname;
    }
}
