package vn.doancnpm.mvp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class AccountingWorkbook {
    private static final int LIMIT=24*1024*1024;
    private static final String MAIN="http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String DOC_REL="http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String REL="http://schemas.openxmlformats.org/package/2006/relationships";
    private int size;

    static byte[] encode(String format,List<OwnerAccountingService.Sheet> sheets) {
        return new AccountingWorkbook().archive(format,sheets);
    }

    private byte[] archive(String format,List<OwnerAccountingService.Sheet> sheets) {
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)){
            if("xlsx".equals(format)){
                var types=new StringBuilder("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
                var book=new StringBuilder("<workbook xmlns=\""+MAIN+"\" xmlns:r=\""+DOC_REL.substring(0,DOC_REL.length()-1)+"\"><sheets>");
                var links=new StringBuilder("<Relationships xmlns=\""+REL+"\">");
                for(int i=1;i<=sheets.size();i++){
                    var sheet=sheets.get(i-1);
                    String part="worksheets/sheet"+i+".xml";
                    types.append("<Override PartName=\"/xl/").append(part).append("\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                    book.append("<sheet name=\"").append(sheet.name()).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
                    links.append(link(i,"worksheet",part));
                    put(zip,"xl/"+part,xml(sheet));
                }
                put(zip,"[Content_Types].xml",types+"</Types>");
                put(zip,"_rels/.rels","<Relationships xmlns=\""+REL+"\">"+link(1,"officeDocument","xl/workbook.xml")+"</Relationships>");
                put(zip,"xl/workbook.xml",book+"</sheets></workbook>");
                put(zip,"xl/_rels/workbook.xml.rels",links+"</Relationships>");
            } else for(var sheet:sheets)put(zip,sheet.name()+".csv",csv(sheet));
        }catch(IOException e){throw new UncheckedIOException(e);}
        return bytes.toByteArray();
    }

    private static String link(int id,String type,String path){
        return "<Relationship Id=\"rId"+id+"\" Type=\""+DOC_REL+type+"\" Target=\""+path+"\"/>";
    }

    private static String csv(OwnerAccountingService.Sheet sheet){
        var result=new StringBuilder("\uFEFF").append(String.join(",",sheet.columns())).append("\r\n");
        for(var row:sheet.rows()){
            result.append(String.join(",",sheet.columns().stream().map(key->OwnerAccountingService.cell(row.get(key))).toList())).append("\r\n");
            bounded(result);
        }
        return result.toString();
    }

    private static String xml(OwnerAccountingService.Sheet sheet){
        var result=new StringBuilder("<worksheet xmlns=\""+MAIN+"\"><sheetData>");
        row(result,sheet.columns());
        for(var values:sheet.rows()){
            row(result,sheet.columns().stream().map(values::get).toList());
            bounded(result);
        }
        return result.append("</sheetData></worksheet>").toString();
    }

    private static void row(StringBuilder target,List<?> values){
        target.append("<row>");
        for(Object value:values){
            // Excel only represents 15 significant digits exactly. Preserve larger numeric evidence as text.
            String raw=value==null?"":value.toString();
            if(value instanceof Number&&raw.replaceAll("[^0-9]","").length()<=15)
                target.append("<c><v>").append(raw).append("</v></c>");
            else target.append("<c t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(raw
                    .replaceAll("[\\p{Cc}\\p{Cf}]"," ").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"))
                    .append("</t></is></c>");
        }
        target.append("</row>");
    }

    private static void bounded(StringBuilder text){
        if(text.length()>LIMIT)throw new MvpProblem(422,"MVP_EXPORT_TOO_LARGE");
    }

    private void put(ZipOutputStream zip,String name,String text)throws IOException{
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        size+=bytes.length;
        if(size>LIMIT)throw new MvpProblem(422,"MVP_EXPORT_TOO_LARGE");
        zip.putNextEntry(new ZipEntry(name));zip.write(bytes);zip.closeEntry();
    }
}
