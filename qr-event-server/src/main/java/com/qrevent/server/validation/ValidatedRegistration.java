package com.qrevent.server.validation;

import java.util.ArrayList;
import java.util.List;

/**
 * Validated and normalized registration data ready for image and database
 * processing.
 */
public record ValidatedRegistration(String name,
                                    String phone,
                                    String email,
                                    List<Companion> companions,
                                    String paymentProofBase64) {

    public ValidatedRegistration {
        companions = List.copyOf(companions);
    }

    public List<Person> allPeople() {
        List<Person> people = new ArrayList<>(companions.size() + 1);
        people.add(new Person(name, email, true));
        for (Companion companion : companions) {
            people.add(new Person(companion.name(), companion.email(), false));
        }
        return List.copyOf(people);
    }

    public List<String> allEmails() {
        return allPeople().stream().map(Person::email).toList();
    }

    public record Companion(String name, String email) {
    }

    public record Person(String name, String email, boolean leader) {
    }
}
