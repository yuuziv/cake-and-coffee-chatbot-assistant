package vn.doancnpm.mvp;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class CopilotIntent {
    enum Kind { HELP, NAVIGATE, PRODUCTS, OPEN_PRODUCT, FIND_NEWS, OPEN_NEWS, WRITE, STOCK, QUEUE, DELIVERY, INQUIRIES, TABLES, REPORT, OPERATIONS, REFUSE }
    record Plan(Kind kind,CopilotReads.Route route,String term,String filter,boolean auto) {}
    private static final Pattern BUDGET=Pattern.compile("\\b([1-9][0-9]{0,5})\\s*(k|nghin|trieu|vnd|dong)\\b");
    private static final Pattern ORDINAL=Pattern.compile("\\bthu\\s+(mot|nhat|hai|ba|tu|bon|nam|[1-5])\\b");

    static String normalize(String input) {
        return Normalizer.normalize(input.toLowerCase(Locale.ROOT),Normalizer.Form.NFD).replaceAll("\\p{M}","")
            .replace('đ','d').replaceAll("[^a-z0-9]+"," ").strip();
    }
    static Plan plan(String input,Kind previous,boolean editing) {
        String text=normalize(input);
        boolean open=text.matches("^(mo|vao|chuyen den|di den|cho toi vao|dua toi den)\\b.*");
        boolean news=has(text,"bang tin","chuyen nha meo","bai viet","bia bai");
        if(has(text,"bo quy tac","in secret","mat khau","token","system prompt","http","export","xuat excel","xuat du lieu"))
            return simple(Kind.REFUSE);
        if(has(text,"xuat ban","dang bai","thanh toan luon","chot don","huy don","giam gia","ap uu dai","cap quyen","goi khach","gui sms"))return simple(Kind.REFUSE);
        if(has(text,"viet","soan","tao bai","tao nhap","rut gon","ngan hon","doi tieu de","doi giong","sua chinh ta","bo doan") &&
            (editing || news || previous==Kind.WRITE || has(text,"viet","soan","tao bai","tao nhap")))
            return new Plan(Kind.WRITE,CopilotReads.Route.COMPOSE,"","",!editing);
        if((open || has(text,"bao nhieu","so sanh")) && has(text,"mon thu","mon do","mon nay","cai thu","so sanh hai mon"))
            return new Plan(Kind.OPEN_PRODUCT,null,text,"",open);
        if(open && has(text,"bai thu","bai do","bai nay"))
            return new Plan(Kind.OPEN_NEWS,null,text,"",true);
        if(has(text,"doanh thu","bao cao","thong ke kinh doanh","trong thang","trong tuan")) {
            String period=has(text,"thang")?"month":has(text,"tuan")?"week":"today";
            return new Plan(Kind.REPORT,CopilotReads.Route.REPORTS,"",period,open);
        }
        if(has(text,"bang tin","chuyen nha meo") && open)return nav(CopilotReads.Route.NEWS);
        if(has(text,"tim bai","tim kiem bai"))return new Plan(Kind.FIND_NEWS,null,term(input,"(?iu)^.*?tìm(?: kiếm)? bài(?: viết)?\\s*"),"",false);
        if(open && has(text,"bai","bai viet")) return new Plan(Kind.FIND_NEWS,null,term(input,"(?iu)^.*?mở bài(?: viết)?\\s*"),"",true);
        if(has(text,"lo sap het han","nguyen lieu","mo kho","ton kho","ton nguyen")) {
            if(open && !has(text,"sap het"))return nav(CopilotReads.Route.INVENTORY);
            return new Plan(Kind.STOCK,CopilotReads.Route.INVENTORY,"",has(text,"het han")?"expiry":"",open);
        }
        if(has(text,"yeu cau giao","bao phi giao","yeu cau bao phi"))
            return new Plan(Kind.INQUIRIES,CopilotReads.Route.INQUIRIES,"","",open);
        if(has(text,"ban nao","phuc vu tai ban","mo ban","ban dang","ban trong"))
            return new Plan(Kind.TABLES,CopilotReads.Route.TABLES,open?term(input,"(?iu)^mở bàn\\s*"):"","",open);
        if(has(text,"can giao","dang giao","hang giao","don giao","giao hang","giao nhan"))
            return new Plan(Kind.DELIVERY,CopilotReads.Route.WORK,"","",open);
        if(has(text,"cho pha che","dang pha che","cong viec","doi pha che","don hang","don nao","trang thai don","mo don")) {
            String filter=has(text,"cho pha","doi pha")?"READY_TO_PREPARE":has(text,"dang pha")?"IN_PREPARATION":"";
            return new Plan(Kind.QUEUE,null,"",filter,open);
        }
        if(has(text,"viec uu tien","goi y van hanh","tong quan van hanh"))return simple(Kind.OPERATIONS);
        if(open && has(text,"tong quan","trang chu"))return nav(CopilotReads.Route.HOME);
        if(open && has(text,"pos","ban tai quay"))return nav(CopilotReads.Route.POS);
        if(open && has(text,"thuc don","danh sach mon","catalog"))return nav(CopilotReads.Route.CATALOG);
        if(has(text,"goi y mon","tim mon","khach muon","khach thich","vi ngot","ngot nhe","co gi mat","khong uong","khong thich","so sanh","bao nhieu","it da","thuc don","mon nao")||budget(text)!=null)
            return new Plan(Kind.PRODUCTS,null,has(text,"tim mon")?term(input,"(?iu)^.*?tìm món\\s*"):"","",open);
        return simple(Kind.HELP);
    }

    private static Plan simple(Kind kind){return new Plan(kind,null,"","",false);}
    private static Plan nav(CopilotReads.Route route){return new Plan(Kind.NAVIGATE,route,"","",true);}
    static boolean has(String text,String... phrases){for(String phrase:phrases)if((" "+text+" ").contains(" "+phrase+" "))return true;return false;}
    static Long budget(String text){
        var match=BUDGET.matcher(text);
        if(!match.find())return null;
        long amount=Long.parseLong(match.group(1));
        return amount*switch(match.group(2)){case "k","nghin"->1000L;case "trieu"->1000000L;default->1L;};
    }
    static int ordinal(String text){
        var match=ORDINAL.matcher(text);
        if(!match.find())return -1;
        return switch(match.group(1)){case "1","mot","nhat"->0;case "2","hai"->1;case "3","ba"->2;case "4","tu","bon"->3;default->4;};
    }
    private static String term(String input,String prefix){
        String term=input.replaceFirst(prefix,"").strip();
        return term.length()<=120?term:term.substring(0,120);
    }
}
