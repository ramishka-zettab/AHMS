package com.zettab.ahms.sync;

import tools.jackson.databind.JsonNode;

/**
 * What a computer seals in a {@link SealedCopy}: the UTF-8 bytes of a JSON object with these five fields
 * (docs/api/sync-upload.md). Other fields are ignored.
 *
 * @param type        the change type, text of at most 100 characters
 * @param payload     the change body, not null
 * @param eventAt     when it happened, as in {@link SyncUpload.Change}, not null
 * @param enteredAt   when the user entered it, not null
 * @param previousSeq the author's previous number on this computer, 0 for none, below this change's number. It is in
 *                    the copy so that a colleague who sends it cannot skip one of the author's entries
 */
record HeldCopy(String type, JsonNode payload, JsonNode eventAt, JsonNode enteredAt, long previousSeq) { }
