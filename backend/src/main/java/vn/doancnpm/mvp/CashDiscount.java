package vn.doancnpm.mvp;

import java.math.BigDecimal;
import java.math.RoundingMode;

final class CashDiscount {
    record Breakdown(long gross, long discount, long net) {}

    static Breakdown quote(long gross, String mode, String value) {
        if (mode == null && value == null) return new Breakdown(gross, 0, gross);
        if (mode == null || value == null) throw invalid();
        long discount;
        if ("AMOUNT".equals(mode) && value.matches("(?:0|[1-9][0-9]{0,18})")) {
            try { discount = Long.parseLong(value); }
            catch (NumberFormatException overflow) { throw invalid(); }
        } else if ("PERCENT".equals(mode) && value.matches("(?:0|[1-9][0-9]{0,2})(?:\\.[0-9]{1,2})?")) {
            var rate = new BigDecimal(value);
            if (rate.compareTo(BigDecimal.valueOf(100)) > 0) throw invalid();
            discount = BigDecimal.valueOf(gross).multiply(rate).movePointLeft(2)
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
        } else throw invalid();
        if (gross <= discount) throw invalid();
        return new Breakdown(gross, discount, gross - discount);
    }

    static java.util.Map<String,String> preview(Breakdown amount, String tender) {
        var result=new java.util.LinkedHashMap<String,String>();
        result.put("gross",Long.toString(amount.gross()));
        result.put("discount",Long.toString(amount.discount()));
        result.put("net",Long.toString(amount.net()));
        if(tender!=null) {
            long given;
            try {
                if(!tender.matches("[0-9]{1,19}"))throw new NumberFormatException();
                given=Long.parseLong(tender);
            } catch(NumberFormatException invalid) {
                throw new MvpProblem(422,"CASH_TENDER_INVALID");
            }
            if(given<amount.net())throw new MvpProblem(422,"CASH_TENDER_INVALID");
            result.put("change",Long.toString(given-amount.net()));
        }
        return result;
    }

    private static MvpProblem invalid() { return new MvpProblem(422,"TABLE_DISCOUNT_INVALID"); }
    private CashDiscount() {}
}
