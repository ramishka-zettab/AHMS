package com.zettab.ahms.reports;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Objects;
import net.sf.jasperreports.engine.JREmptyDataSource;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignParameter;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.TextAdjustEnum;
import org.springframework.stereotype.Component;

/**
 * Prints one medicine label (AHMS-121). The page is the label, so the caller gives its size in points. A field that
 * needs more lines makes its row taller and pushes the rows below down, onto a further label if it must: nothing is cut off. Each field has
 * one font, so a value is printed in the font of the script it is written in.
 */
@Component
public class DispenseLabelPdf {

    private static final int MARGIN = 6;
    private static final int LINE = 14;
    private static final int FONT_SIZE = 8;
    private static final float MEDICINE_FONT_SIZE = 10f;
    private static final double CAPTION_SHARE = 0.38;

    private record Line(String captionKey, String value) {
    }

    public byte[] render(ReportLanguage language, DispenseLabel label, int width, int height) {
        List<Line> lines = List.of(new Line("dose", label.dose()), new Line("when", label.when()),
            new Line("patient", label.patient()), new Line("quantity", label.quantity()),
            new Line("batch", label.batch()), new Line("expiry", label.expiry()), new Line("rxNo", label.rxNo()));
        int body = (lines.size() + 1) * LINE;
        if (height < body + 2 * MARGIN) {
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
            sheet.row();
            sheet.add(label.medicine(), 0, inner, MEDICINE_FONT_SIZE, true);
            for (Line line : lines) {
                sheet.row();
                sheet.add(text.label("label." + line.captionKey()), 0, caption, FONT_SIZE, true);
                sheet.add(line.value(), caption, inner - caption, FONT_SIZE, false);
            }
            JasperReport report = JasperCompileManager.compileReport(design);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            JasperExportManager.exportReportToPdfStream(
                JasperFillManager.fillReport(report, sheet.values, new JREmptyDataSource(1)), out);
            return out.toByteArray();
        } catch (JRException e) {
            // The message stays fixed: the values name a patient.
            throw new IllegalStateException("dispense label could not be rendered", e);
        }
    }

    /** The fields of the label. Values go in as parameters, so typed text is never read as an expression. */
    private static final class Sheet {

        private final JasperDesign design;
        private JRDesignBand band;
        private final java.util.Map<String, Object> values = new java.util.HashMap<>();

        private Sheet(JasperDesign design) {
            this.design = design;
        }

        /** A band of its own for each row, so that a caption and its value stay together when either one wraps. */
        private void row() {
            band = new JRDesignBand();
            band.setHeight(LINE);
            band.setSplitType(SplitTypeEnum.PREVENT);
            ((JRDesignSection) design.getDetailSection()).addBand(band);
        }

        private void add(String value, int x, int width, float size, boolean bold) throws JRException {
            String name = "v" + values.size();
            String shown = Objects.requireNonNullElse(value, "");
            values.put(name, shown);
            JRDesignParameter parameter = new JRDesignParameter();
            parameter.setName(name);
            parameter.setValueClass(String.class);
            design.addParameter(parameter);
            JRDesignTextField field = new JRDesignTextField(design);
            field.setX(x);
            field.setWidth(width);
            field.setHeight(LINE);
            field.setFontName(scriptOf(shown).font());
            field.setFontSize(size);
            field.setBold(bold);
            field.setTextAdjust(TextAdjustEnum.STRETCH_HEIGHT);
            field.setExpression(new JRDesignExpression("$P{" + name + "}"));
            band.addElement(field);
        }

        private static ReportLanguage scriptOf(String value) {
            return value.codePoints().mapToObj(Character.UnicodeScript::of)
                .map(script -> switch (script) {
                    case SINHALA -> ReportLanguage.SI;
                    case TAMIL -> ReportLanguage.TA;
                    default -> null;
                })
                .filter(Objects::nonNull).findFirst().orElse(ReportLanguage.EN);
        }
    }
}
