package vn.doancnpm.assistant;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class PromptEngine {
    private final String guest,customer;
    public PromptEngine(){
        String core=String.join("\n",List.of(load("core.txt"),load("security.txt"),load("grounding.txt"),load("memory.txt"),load("personality.txt")));
        guest=core+"\n"+load("guest.txt");customer=core+"\n"+load("customer.txt");
        if(ContextBuilder.cost(guest)>2300||ContextBuilder.cost(customer)>2300)throw new IllegalStateException("Assistant prompt budget exceeded");
    }
    private static String load(String name){
        try(var in=PromptEngine.class.getResourceAsStream("/assistant/prompts/v1/"+name)){
            if(in==null)throw new IllegalStateException("Missing assistant prompt");
            byte[] bytes=in.readNBytes(8193);
            String value=new String(bytes,StandardCharsets.UTF_8).strip();
            if(bytes.length>8192||value.isBlank())throw new IllegalStateException("Invalid assistant prompt");
            return value;
        }catch(IOException e){throw new IllegalStateException("Cannot load assistant prompt");}
    }
    String system(boolean guest){return guest?this.guest:customer;}
}
