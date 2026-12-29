package com.zettab.ahms.reports;

/** A produced file. */
record ReportFile(String name, String contentType, byte[] content) {
}
