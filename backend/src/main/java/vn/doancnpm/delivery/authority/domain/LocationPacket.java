package vn.doancnpm.delivery.authority.domain;

import java.text.Normalizer;
import java.time.Instant;
import java.util.UUID;

/** Protected structured PII. No debug representation of addresses or coordinates. */
public record LocationPacket(String latitude, String longitude, String datum, String reference,
                             String street, String entrance, String unit, UUID sourceRef, Instant capturedAt) {
    public LocationPacket {
        var coordinate=ExactCoordinate.parse(latitude,longitude);
        latitude=coordinate.latitudeToken(); longitude=coordinate.longitudeToken();
        if (!"WGS84".equals(datum) || !("COURIER_HANDOFF".equals(reference) || "DESTINATION_ENTRANCE".equals(reference))
            || capturedAt==null || sourceRef==null) throw AuthorityProblem.invalid();
        street=text(street,120,false); entrance=text(entrance,120,false); unit=text(unit,40,true);
    }
    private static String text(String value,int max,boolean optional) {
        if(value==null) { if(optional) return ""; throw AuthorityProblem.invalid(); }
        String result=Normalizer.normalize(value.strip(),Normalizer.Form.NFC);
        if ((!optional&&result.isBlank()) || result.codePointCount(0,result.length())>max ||
            result.codePoints().anyMatch(c->Character.isISOControl(c) || c>=0xd800&&c<=0xdfff)) throw AuthorityProblem.invalid();
        return result;
    }
    @Override public String toString() {return "LocationPacket[redacted]";}
}
