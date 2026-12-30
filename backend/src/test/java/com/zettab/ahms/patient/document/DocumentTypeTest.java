package com.zettab.ahms.patient.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DocumentTypeTest {

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void theThreeAllowedTypesAreFoundByTheirFirstBytes() {
        assertThat(DocumentType.of(text("%PDF-1.7\n..."))).contains(DocumentType.PDF);
        assertThat(DocumentType.of(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0))).contains(DocumentType.JPEG);
        assertThat(DocumentType.of(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0)))
            .contains(DocumentType.PNG);
    }

    @Test
    void anythingElseIsRefused() {
        assertThat(DocumentType.of(text("<html><script>alert(1)</script>"))).isEmpty();
        assertThat(DocumentType.of(text("<svg xmlns=\"http://www.w3.org/2000/svg\"/>"))).isEmpty();
        assertThat(DocumentType.of(text("MZ\u0000\u0000"))).isEmpty();
        assertThat(DocumentType.of(text("PK\u0003\u0004"))).isEmpty();
        assertThat(DocumentType.of(text(" %PDF-1.7"))).isEmpty();
        assertThat(DocumentType.of(text("%PD"))).isEmpty();
        assertThat(DocumentType.of(bytes(0x89, 'P', 'N', 'G'))).isEmpty();
        assertThat(DocumentType.of(new byte[0])).isEmpty();
    }

    @Test
    void theNameIsStrippedOfPathsAndHiddenCharacters() {
        assertThat(PatientDocumentService.cleanName("C:\\scans\\x-ray.pdf")).isEqualTo("x-ray.pdf");
        assertThat(PatientDocumentService.cleanName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(PatientDocumentService.cleanName("a\u202Efdp\u0000\r\n.exe")).isEqualTo("afdp.exe");
        // The Sinhala conjunct joiner is part of the word.
        assertThat(PatientDocumentService.cleanName("ශ්\u200Dරී.pdf")).isEqualTo("ශ්\u200Dරී.pdf");
        assertThat(PatientDocumentService.cleanName("  ")).isEqualTo("document");
        assertThat(PatientDocumentService.cleanName(null)).isEqualTo("document");
        String longName = PatientDocumentService.cleanName("😀".repeat(300));
        assertThat(longName.codePointCount(0, longName.length())).isEqualTo(255);
    }
}
