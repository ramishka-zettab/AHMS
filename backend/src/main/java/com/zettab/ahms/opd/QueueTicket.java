package com.zettab.ahms.opd;

import java.time.Instant;
import java.time.LocalDate;

/** What is printed on a token ticket. No patient data. */
public record QueueTicket(long tokenId, String tokenNo, String room, LocalDate date, Instant issuedAt) {
}
