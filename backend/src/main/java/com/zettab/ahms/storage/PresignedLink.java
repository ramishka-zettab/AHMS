package com.zettab.ahms.storage;

import java.net.URL;
import java.time.Instant;

/** A link that gives one object to whoever holds it, until it expires. Never log or store it. */
public record PresignedLink(URL url, Instant expiresAt) {
}
