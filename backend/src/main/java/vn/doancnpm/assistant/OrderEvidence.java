package vn.doancnpm.assistant;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Conservative evidence from the latest user turn only. No inference or catalog writes. */
final class OrderEvidence {
    private OrderEvidence(){}
    private static final String WORDS="một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười";
    private static final String NUMBER="(?:[0-9]+|"+WORDS+")";
    private static final Pattern COUNT=Pattern.compile("(?U)(?<![\\p{L}\\p{N}])(-?"+NUMBER+")\\s*(?:ly|cốc|phần|cái|chiếc|suất|hộp)(?![\\p{L}\\p{N}])");
    private static final Pattern COUNT_ONLY=Pattern.compile("(?U)^(?:số lượng\\s*[:=]?\\s*|lấy\\s+)?(-?"+NUMBER+")(?:\\s*(?:ly|cốc|phần|cái|chiếc|suất|hộp))?$");
    private static final Pattern SIZE=Pattern.compile("(?U)(?<![\\p{L}\\p{N}])(?:size|cỡ|kích cỡ)\\s*[:=]?\\s*([\\p{L}\\p{N}-]+)");
    private static final Pattern SIZE_ONLY=Pattern.compile("(?U)^(?:ly\\s+)?(xs|s|m|l|xl|xxl|xxxl|nhỏ|vừa|lớn)$");
    private static final Pattern NEW_ORDER=Pattern.compile("(?U)(?:^|[,;.!?]\\s*)(?:mèo ơi[, ]+)?(?:cho\\s+(?:(?:t|tao|tôi|mình|em|anh|chị|bạn)\\s+)?|lấy\\s+|đặt\\s+|thêm\\s+vào\\s+giỏ\\s+)");
    private static final Pattern NEGATED=Pattern.compile("(?U)(?<![\\p{L}\\p{N}])(?:không|đừng|bỏ|trừ|hoặc)(?![\\p{L}\\p{N}])");
    private static final Pattern CONFIGURATION_CORRECTION=Pattern.compile(
        "^không,\\s*"+NUMBER+"\\s*(?:ly|cốc|phần)\\s+(?:ly|size|cỡ)\\s+(?:xs|s|m|l|xl|nhỏ|vừa|lớn)(?: thôi)?$");
    private static final Pattern MULTIPLE_ITEMS=Pattern.compile(
        "(?U)(?:^|\\s)(?:[2-9]|10|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười)\\s+món\\s+.+\\s+và\\s+.+");
    private static final Pattern MULTIPLE_REFERENCE=Pattern.compile(
        "^(?:(?:lấy|chọn|cho t|cho mình) )?cả (?:hai|2)(?: món)?$");
    // Full, bounded purchase grammar. No arbitrary trailing instructions.
    private static final Pattern LITERAL_ORDER=Pattern.compile(
        "(?U)^(?:mèo ơi[, ]+)?(?:cho\\s+(?:(?:t|tao|tôi|mình|em|anh|chị|bạn)\\s+)?|lấy\\s+)(?:thêm\\s+)?"+
        NUMBER+"\\s*(?:ly|cốc|phần|cái|chiếc|suất|hộp)\\s+([\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} -]{0,79}?)\\s+"+
        "(?:size|cỡ)\\s*[:=]?\\s*([\\p{L}\\p{N}-]+)((?:\\s*,\\s*[^,;.!?]+)*)$");
    private static final Pattern PRICE_QUOTE=Pattern.compile("giá\\s+[0-9]{1,9}\\s*(?:k|nghìn|ngàn|đ|đồng|vnd)(?:\\s+thôi)?");
    record Literal(String product,String size,List<String> options,boolean priceRequested){}
    static Optional<Literal> literalOrder(String current){
        if(negated(current))return Optional.empty();
        var m=LITERAL_ORDER.matcher(shortText(current));
        if(!m.matches())return Optional.empty();
        var options=new ArrayList<String>();boolean price=false;
        for(String segment:m.group(3).split(",")){
            String label=segment.strip();if(label.isEmpty())continue;
            if(PRICE_QUOTE.matcher(label).matches()){
                if(price)return Optional.empty();price=true;
            }else{
                if(price||label.length()>80||options.size()>=12)return Optional.empty();
                options.add(label);
            }
        }
        return Optional.of(new Literal(m.group(1).strip(),m.group(2),List.copyOf(options),price));
    }
    // Named-item orders without explicit size. Exact public-name lookup is required by caller.
    private static final String ITEM="[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} -]{0,119}";
    private static final String UNIT="(?:ly|cốc|phần|cái|chiếc|suất|hộp)";
    private static final String PERSON="(?:t|tao|tôi|mình|em|anh|chị|bạn)";
    private static final Pattern SIMPLE_PREFIX=Pattern.compile("^(?:mèo ơi[, ]+)?(?:cho\\s+(?:"+PERSON+"\\s+)?|lấy\\s+)(?:thêm\\s+)?(?:(-?"+NUMBER+")\\s+(?:"+UNIT+"\\s+)?)?("+ITEM+")$");
    private static final Pattern SIMPLE_SUFFIX=Pattern.compile("^("+ITEM+"?)\\s+cho\\s+"+PERSON+"(?:\\s+(?:or |hoặc )?món này)?(?:\\s+(-?"+NUMBER+")(?:\\s+"+UNIT+")?)?$");
    record Simple(String product,int quantity){}
    static Optional<Simple> simpleOrder(String current){
        // "or món này" repeats the same named product, not a choice between products.
        String text=shortText(current);
        if(negated(text))return Optional.empty();
        var prefix=SIMPLE_PREFIX.matcher(text);
        if(prefix.matches())return Optional.of(new Simple(prefix.group(2).strip(),prefix.group(1)==null?1:number(prefix.group(1))));
        var suffix=SIMPLE_SUFFIX.matcher(text);
        if(suffix.matches())return Optional.of(new Simple(suffix.group(1).strip(),suffix.group(2)==null?1:number(suffix.group(2))));
        return Optional.empty();
    }
    static String norm(String value){
        return Normalizer.normalize(value,Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
    }
    static String shortText(String value){
        return norm(value).replaceAll("[.!?]+$","").strip()
            .replaceFirst("(?: luôn| nhé| nha| đi| ạ)(?: mèo)?$","").strip();
    }
    static boolean mentions(String current,String label){
        if(label==null||label.isBlank())return false;
        return Pattern.compile("(?U)(?<![\\p{L}\\p{M}\\p{N}])"+Pattern.quote(norm(label))+
            "(?![\\p{L}\\p{M}\\p{N}])").matcher(norm(current)).find();
    }
    static boolean newOrder(String current){return NEW_ORDER.matcher(norm(current)).find();}
    static boolean negated(String current){return NEGATED.matcher(norm(current)).find();}
    static boolean configurationCorrection(String current){return CONFIGURATION_CORRECTION.matcher(shortText(current)).matches();}
    static boolean multipleItems(String current){
        String text=shortText(current);
        return MULTIPLE_ITEMS.matcher(text).find()||MULTIPLE_REFERENCE.matcher(text).matches();
    }
    static boolean reference(String current){
        return mentions(current,"món đó")||mentions(current,"món này")||mentions(current,"ly đó")||mentions(current,"ly này");
    }
    /** null means omitted, -1 means ambiguous or out of range. */
    static Integer quantity(String current){
        String text=norm(current);
        var match=COUNT.matcher(text);Integer result=null;
        while(match.find()){
            if(result!=null)return -1;
            result=number(match.group(1));
            // Do not misinterpret a decimal or a separated thousands number as its suffix.
            if(match.start()>0&&".,/-".indexOf(text.charAt(match.start()-1))>=0)return -1;
        }
        if(result!=null)return result;
        var standalone=COUNT_ONLY.matcher(shortText(current));
        return standalone.matches()?number(standalone.group(1)):null;
    }
    private static int number(String text){
        int i=List.of(WORDS.split("\\|")).indexOf(text);
        if(i>=0)return i+1;
        try{int n=Integer.parseInt(text);return n>=1&&n<=10?n:-1;}
        catch(NumberFormatException invalid){return -1;}
    }
    /** Multiple size tokens are ambiguous, not an instruction to choose the last one. */
    static List<String> sizes(String current){
        var values=new LinkedHashSet<String>();var match=SIZE.matcher(norm(current));
        while(match.find())values.add(match.group(1));
        if(values.isEmpty()){
            var standalone=SIZE_ONLY.matcher(shortText(current));
            if(standalone.matches())values.add(standalone.group(1));
        }
        return List.copyOf(values);
    }
    static boolean literalProduct(String current,String name){
        if(mentions(current,name))return true;
        // Only accept a multi-word prefix of a real product name, never a guessed synonym.
        String n=norm(name);int last=n.lastIndexOf(' ');
        return last>0&&n.substring(0,last).contains(" ")&&mentions(current,n.substring(0,last));
    }
}
