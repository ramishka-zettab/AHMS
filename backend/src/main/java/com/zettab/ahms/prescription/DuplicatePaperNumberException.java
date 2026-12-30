package com.zettab.ahms.prescription;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;

/** The paper number is on another prescription: a field error online, its own refusal code for an upload. */
class DuplicatePaperNumberException extends InvalidInputException {

    DuplicatePaperNumberException() {
        super(List.of(FieldIssue.of("paperNo", "duplicatePaperNo")));
    }
}
