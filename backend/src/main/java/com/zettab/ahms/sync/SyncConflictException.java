package com.zettab.ahms.sync;

/**
 * Thrown by a {@link SyncChangeHandler} when an uploaded change cannot be applied without a person deciding: the
 * record was changed meanwhile, or stock or money do not add up. The handler's work is rolled back, both versions
 * are stored as a conflict, and the change is answered {@code REJECTED} with {@link ConflictKind#code()}.
 */
public class SyncConflictException extends ChangeRejectedException {

    private final transient ConflictDraft draft;

    public SyncConflictException(ConflictDraft draft) {
        super(draft.kind().code());
        this.draft = draft;
    }

    public ConflictDraft draft() {
        return draft;
    }
}
