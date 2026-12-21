package vn.doancnpm.assistant;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Component;
/** Conservative UTF-8 size estimate, not exact tokenizer. Preserve system instructions. */
@Component
public class ContextBuilder {
    static final int BUDGET=3500;
    private final PromptEngine prompts;
    public ContextBuilder(PromptEngine prompts){this.prompts=prompts;}
    static int cost(String text){return text.getBytes(StandardCharsets.UTF_8).length+32;}
    static boolean safeText(String text){return !text.contains("<|")&&!text.contains("|>")&&text.codePoints().noneMatch(c->(Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t')||(c>=0xD800&&c<=0xDFFF));}
    List<Map<String,String>> build(boolean guest,List<ConversationMemory.Turn> history,String message){
        String system=prompts.system(guest);int used=cost(system)+cost(message);
        if(!safeText(message)||used>BUDGET)throw new OllamaAssistant.Failure(400,"ASSISTANT_CONTEXT_LIMIT");
        var recent=new ArrayDeque<Map<String,String>>();
        for(int i=history.size()-1;i>=0;i--){
            var turn=history.get(i);int pair=cost(turn.question())+cost(turn.answer());
            if(used+pair>BUDGET||!safeText(turn.question())||!safeText(turn.answer()))break;
            recent.addFirst(Map.of("role","assistant","content",turn.answer()));
            recent.addFirst(Map.of("role","user","content",turn.question()));used+=pair;
        }
        var messages=new ArrayList<Map<String,String>>();
        messages.add(Map.of("role","system","content",system));messages.addAll(recent);messages.add(Map.of("role","user","content",message));
        return List.copyOf(messages);
    }
}
