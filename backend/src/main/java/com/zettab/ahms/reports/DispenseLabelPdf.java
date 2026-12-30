package com.zettab.ahms.reports;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Objects;
import net.sf.jasperreports.engine.JREmptyDataSource;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignParameter;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import org.springframework.stereotype.Component;

/**
 * Prints one medicine label (AHMS-121). The page is the label, so the caller gives its size in points. A value too long
 * for its column runs over several lines, and onto a further label if it must: nothing is cut off. A caption and its
 * value start on the same line. Scripts may be mixed; a character none of the fonts has is refused.
 */
@Component
public class DispenseLabelPdf {

    private static final int MARGIN = 6;
    private static final String FONT_SET = "AHMS Label";
    private static final int LINE = 14;
    private static final int FONT_SIZE = 8;
    private static final float MEDICINE_FONT_SIZE = 10f;
    private static final double CAPTION_SHARE = 0.45;
    /** Kept free in each column, so that JasperReports never wraps a line that was measured to fit. */
    private static final int SLACK = 4;
    /** The medicine and the seven captioned rows, one line each. */
    static final int MIN_HEIGHT = rowHeight(true, MEDICINE_FONT_SIZE) + 7 * rowHeight(true, FONT_SIZE) + 2 * MARGIN;

    private record Line(String captionKey, String value) {
    }

    public byte[] render(ReportLanguage language, DispenseLabel label, int width, int height) {
        List<Line> lines = List.of(new Line("dose", label.dose()), new Line("when", label.when()),
            new Line("patient", label.patient()), new Line("quantity", label.quantity()),
            new Line("batch", label.batch()), new Line("expiry", label.expiry()), new Line("rxNo", label.rxNo()));
        if (height < MIN_HEIGHT) {
            throw new IllegalArgumentException("label too small for its lines");
        }
        ReportText text = ReportText.of(language);
        int inner = width - 2 * MARGIN;
        int caption = (int) (inner * CAPTION_SHARE);
        try {
            JasperDesign design = new JasperDesign();
            design.setName("dispense-label");
            design.setPageWidth(width);
            design.setPageHeight(height);
            design.setColumnWidth(inner);
            design.setLeftMargin(MARGIN);
            design.setRightMargin(MARGIN);
            design.setTopMargin(MARGIN);
            design.setBottomMargin(MARGIN);
            Sheet sheet = new Sheet(design);
            for (String part : LabelLines.wrap(shown(label.medicine()), true, MEDICINE_FONT_SIZE, inner - SLACK)) {
                sheet.row(true, MEDICINE_FONT_SIZE);
                sheet.add(part, 0, inner, MEDICINE_FONT_SIZE, true);
            }
            for (Line line : lines) {
                List<String> captions = LabelLines.wrap(text.label("label." + line.captionKey()), true, FONT_SIZE,
                    caption - SLACK);
                List<String> values = LabelLines.wrap(shown(line.value()), false, FONT_SIZE, inner - caption - SLACK);
                for (int i = 0; i < Math.max(captions.size(), values.size()); i++) {
                    sheet.row(true, FONT_SIZE);
                    if (i < captions.size()) {
                        sheet.add(captions.get(i), 0, caption, FONT_SIZE, true);
                    }
                    if (i < values.size()) {
                        sheet.add(values.get(i), caption, inner - caption, FONT_SIZE, false);
                    }
                }
            }
            JasperReport report = JasperCompileManager.compileReport(design);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            JasperPrint print = JasperFillManager.fillReport(report, sheet.values, new JREmptyDataSource(1));
            requireWhole(print);
            JasperExportManager.exportReportToPdfStream(print, out);
            return out.toByteArray();
        } catch (JRException e) {
            // The message stays fixed: the values name a patient.
            throw new IllegalStateException("dispense label could not be rendered", e);
        }
    }

    private static int rowHeight(boolean bold, float size) {
        // A caption and its value share a row, so it must take the taller of the two weights.
        return Math.max(LINE, Math.max(LabelLines.height(bold, size), LabelLines.height(!bold, size)));
    }

    /** JasperReports drops text that does not fit its field without saying so; a label must not go out like that. */
    private static void requireWhole(JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            for (JRPrintElement element : page.getElements()) {
                if (element instanceof JRPrintText printed && printed.getTextTruncateIndex() != null) {
                    throw new IllegalStateException("dispense label would be printed with text missing");
                }
            }
        }
    }

    private static String shown(String value) {
        return Objects.requireNonNullElse(value, "");
    }

    /** The fields of the label. Values go in as parameters, so typed text is never read as an expression. */
    private static final class Sheet {

        private final JasperDesign design;
        private JRDesignBand band;
        private final java.util.Map<String, Object> values = new java.util.HashMap<>();

        private Sheet(JasperDesign design) {
            this.design = design;
        }

        /** A band for each printed line, so that a label can break between any two. */
        private void row(boolean bold, float size) {
            band = new JRDesignBand();
            band.setHeight(rowHeight(bold, size));
            band.setSplitType(SplitTypeEnum.PREVENT);
            ((JRDesignSection) design.getDetailSection()).addBand(band);
        }

        private void add(String value, int x, int width, float size, boolean bold) throws JRException {
            String name = "v" + values.size();
            values.put(name, value);
            JRDesignParameter parameter = new JRDesignParameter();
            parameter.setName(name);
            parameter.setValueClass(String.class);
            design.addParameter(parameter);
            JRDesignTextField field = new JRDesignTextField(design);
            field.setX(x);
            field.setWidth(width);
            field.setHeight(rowHeight(bold, size));
            field.setFontName(FONT_SET);
            field.setFontSize(size);
            field.setBold(bold);
            field.setExpression(new JRDesignExpression("$P{" + name + "}"));
            band.addElement(field);
        }
    }
}
