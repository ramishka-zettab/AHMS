package com.zettab.ahms.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JRStyle;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.design.JRDesignStyle;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.xml.JRXmlLoader;
import org.springframework.stereotype.Component;

/**
 * Fills a template and returns the PDF. A template names no font: its default style gets the font of the report
 * language, so each language is compiled once. Cells arrive already formatted.
 */
@Component
class ReportPdf {

    private final Map<String, JasperReport> compiled = new ConcurrentHashMap<>();

    byte[] render(String template, ReportText text, List<ReportColumn> columns, String title, String period,
            String generated, List<List<String>> rows) {
        List<Map<String, ?>> data = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            Map<String, Object> fields = new HashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                fields.put(columns.get(i).key(), row.get(i));
            }
            data.add(fields);
        }
        Map<String, Object> params = new HashMap<>();
        params.put(JRParameter.REPORT_LOCALE, java.util.Locale.ROOT);
        params.put(JRParameter.REPORT_RESOURCE_BUNDLE, text.bundle());
        params.put("title", title);
        params.put("period", period);
        params.put("generated", generated);
        try {
            JasperReport report = compiled.computeIfAbsent(text.language() + " " + template,
                key -> compile(template, text.language()));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            JasperExportManager.exportReportToPdfStream(
                JasperFillManager.fillReport(report, params, new JRMapCollectionDataSource(data)), out);
            return out.toByteArray();
        } catch (JRException e) {
            throw new IllegalStateException("report " + template + " could not be rendered", e);
        }
    }

    private static JasperReport compile(String template, ReportLanguage language) {
        try (InputStream in = ReportPdf.class.getResourceAsStream("/" + template)) {
            JasperDesign design = JRXmlLoader.load(in);
            for (JRStyle style : design.getStyles()) {
                ((JRDesignStyle) style).setFontName(language.font());
            }
            return JasperCompileManager.compileReport(design);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (JRException e) {
            throw new IllegalStateException("report " + template + " could not be compiled", e);
        }
    }
}
