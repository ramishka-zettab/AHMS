package com.zettab.ahms.patient.duplicate;

import java.time.LocalDate;

/** One side of a flagged pair, with the fields a reviewer compares. Read-only: nothing here is written back. */
public record DuplicatePatient(long id, String pid, String firstName, String lastName, LocalDate dateOfBirth,
        String sexCode, String mobile, String nic, String cityCode, String status) {
}
