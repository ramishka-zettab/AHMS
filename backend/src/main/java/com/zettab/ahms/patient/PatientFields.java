package com.zettab.ahms.patient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The editable patient details as flat field to text, the shape a sync conflict compares and merges. */
final class PatientFields {

    private PatientFields() { }

    static Map<String, String> of(PatientDetails p) {
        return of(p.mobile(), p.email(), p.address(), p.cityCode(), p.patientType(), p.emergencyContact());
    }

    /**
     * A change as sent. A missing emergency contact leaves the record's own, so its fields are left out: what the
     * computer did not send is never shown as its version and never written back.
     */
    static Map<String, String> of(PatientUpdateRequest r) {
        Map<String, String> values = of(r.mobile(), r.email(), r.address(), r.cityCode(), r.patientType(),
            r.emergencyContact());
        if (r.emergencyContact() == null) {
            values.keySet().removeAll(List.of("emergencyName", "emergencyRelationship", "emergencyPhone"));
        }
        return values;
    }

    static PatientUpdateRequest toRequest(Map<String, String> v, long version) {
        String name = v.get("emergencyName");
        String relationship = v.get("emergencyRelationship");
        String phone = v.get("emergencyPhone");
        EmergencyContactInput contact = name == null && relationship == null && phone == null
            ? null : new EmergencyContactInput(name, relationship, phone);
        return new PatientUpdateRequest(version, v.get("mobile"), v.get("email"), v.get("address"),
            v.get("cityCode"), v.get("patientType"), contact);
    }

    private static Map<String, String> of(String mobile, String email, String address, String cityCode,
            String patientType, EmergencyContactInput contact) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("mobile", text(mobile));
        values.put("email", text(email));
        values.put("address", text(address));
        values.put("cityCode", text(cityCode));
        values.put("patientType", text(patientType));
        values.put("emergencyName", contact == null ? null : text(contact.name()));
        values.put("emergencyRelationship", contact == null ? null : text(contact.relationshipCode()));
        values.put("emergencyPhone", contact == null ? null : text(contact.phone()));
        return values;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
