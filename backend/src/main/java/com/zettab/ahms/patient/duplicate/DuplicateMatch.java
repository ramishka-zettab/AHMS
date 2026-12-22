package com.zettab.ahms.patient.duplicate;

import java.util.List;

/** A saved patient who looks like the one being typed in. Only what reception needs to open the right record. */
public record DuplicateMatch(String pid, String firstName, String lastName, int score, List<String> reasons) {
}
