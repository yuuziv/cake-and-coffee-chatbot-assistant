package vn.doancnpm.assistant;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletRequest;
import vn.doancnpm.cart.application.CartSession;
import vn.doancnpm.cart.application.CartReadService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
/** Do not hold session lock across inference; recheck current session and lease before publishing. */
@Component
public class ConversationOrchestrator {
    private final OllamaAssistant ollama;private final ContextBuilder context;private final ConversationMemory memory;private final AssistantAuthorization auth;private final CatalogGrounding catalog;private final OrderDraftService orders;private final CartSession cartSession;private final CartReadService cartRead;private final RecommendationService recommendations;
    public ConversationOrchestrator(OllamaAssistant ollama,ContextBuilder context,ConversationMemory memory,AssistantAuthorization auth,CatalogGrounding catalog,OrderDraftService orders,CartSession cartSession,CartReadService cartRead,RecommendationService recommendations){this.ollama=ollama;this.context=context;this.memory=memory;this.auth=auth;this.catalog=catalog;this.orders=orders;this.cartSession=cartSession;this.cartRead=cartRead;this.recommendations=recommendations;}
    ConversationMemory.View chat(HttpSession session,Authentication authentication,AssistantAuthorization.Scope scope,AssistantController.Input input,HttpServletRequest request){
        ConversationMemory.Lease lease;
        synchronized(session){
            if(!scope.equals(auth.resolve(session,authentication)))throw AssistantAuthorization.denied();
            memory.bind(session,scope.key());lease=memory.begin(scope.key(),input.conversationId(),input.revision());
        }
        try{
            // Always validate the current input budget, even for local fallbacks.
            var messages=context.build(scope.guest(),lease.history(),input.message());
            var nextState=new java.util.concurrent.atomic.AtomicReference<>(lease.catalogState());
            java.util.function.Function<CatalogRequest,OllamaAssistant.Reply> lookup=search->{
                var result=catalog.lookupWithState(search);
                nextState.set(result.state());
                return result.reply();
            };
            var orderResult=new java.util.concurrent.atomic.AtomicReference<OrderDraftService.Result>();
            java.util.function.Function<OrderDraftService.Result,OllamaAssistant.Reply> acceptOrder=result->{
                orderResult.set(result);
                var prior=lease.catalogState();
                if(result.productId()!=null){
                    nextState.set(new CatalogRequest(result.productName(),CatalogRequest.Kind.ANY,null,
                        CatalogRequest.Mode.DETAIL,prior==null?null:prior.rememberedBudget())
                        .withSelection(result.productId(),result.productName()));
                }else if(prior!=null)nextState.set(prior.withSelection(null,null));
                return new OllamaAssistant.Reply(result.message());
            };
            var cartResult=new java.util.concurrent.atomic.AtomicReference<CartConversation.Result>();
            var prior=lease.catalogState();
            var recommendationState=lease.recommendations();
            var guard=ConversationGuard.beforeInference(input.message());
            var guidance=AssistantServiceGuidance.reply(input.message());
            var cartCommand=CartConversation.parse(input.message());
            var recommend=RecommendationService.parse(input.message(),recommendationState);
            var choose=RecommendationService.choice(input.message());
            var followUp=CatalogFollowUp.resolve(input.message(),prior);
            var comparison=CatalogFollowUp.comparison(input.message());
            String raw;
            if(guard.isPresent())raw=guard.get();
            else if(guidance.isPresent())raw=guidance.get();
            else if(cartCommand.isPresent()){
                var result=CartConversation.prepare(cartCommand.get(),currentCart(session,authentication,scope,request),
                    prior==null?null:prior.rememberedBudget());
                cartResult.set(result);raw=result.message();
            }else if(recommend.isPresent()){
                var kind=RecommendationService.kind(input.message(),recommendationState);
                var result=recommendations.recommend(recommend.get(),prior==null?null:prior.rememberedBudget(),
                    currentCart(session,authentication,scope,request),kind);
                recommendationState=result.state();raw=result.message();
                nextState.set(new CatalogRequest("",kind,null,CatalogRequest.Mode.BROWSE,
                    prior==null?null:prior.rememberedBudget()));
            }else if(choose.isPresent()){
                int index=choose.get();
                if(recommendationState==null||index<1||index>recommendationState.items().size())
                    raw="Bạn chọn số trong danh sách gợi ý gần nhất hoặc nhắn gợi ý 2 đồ uống nhé.";
                else{
                    var item=recommendationState.items().get(index-1);
                    var selected=new CatalogRequest(item.name(),recommendationState.kind(),null,CatalogRequest.Mode.DETAIL,
                        prior==null?null:prior.rememberedBudget()).withSelection(item.id(),item.name());
                    raw=acceptOrder.apply(orders.prepare(new OrderProposal(item.name(),"",0,java.util.List.of()),
                        selected,null,input.message())).message();
                }
            }else if(comparison.isPresent()){
                var pair=comparison.get();
                raw=catalog.compare(pair.first(),pair.second()).message();
                nextState.set(new CatalogRequest("",CatalogRequest.Kind.ANY,null,CatalogRequest.Mode.BROWSE,
                    prior==null?null:prior.rememberedBudget()));
            }else if(followUp.isPresent()){
                System.getLogger(ConversationOrchestrator.class.getName()).log(System.Logger.Level.INFO,
                    "assistant local catalog mode {0}",followUp.get().mode().name());
                raw=lookup.apply(followUp.get()).message();
            }else if(CatalogFollowUp.priceReference(input.message())){
                raw="Bạn cho Mèo tên món hoặc vị trí trong danh sách gần nhất để Mèo tra giá nhé.";
            }else if(CatalogFollowUp.ordinal(input.message()).isPresent()){
                raw="Mèo chưa thấy món ở vị trí đó trong kết quả gần nhất. Bạn ghi tên món hoặc tìm lại thực đơn nhé.";
            }else{
                var literal=orders.tryLiteral(input.message(),prior);
                if(literal.isPresent())raw=acceptOrder.apply(literal.get()).message();
                else raw=ollama.chat(messages,lookup,prior,lease.orderPending(),proposal->
                    acceptOrder.apply(orders.prepare(proposal,prior,lease.orderPending(),input.message()))).message();
            }
            if(!ContextBuilder.safeText(raw))throw new OllamaAssistant.Failure(503,"ASSISTANT_UNAVAILABLE");
            String answer=ConversationGuard.afterInference(raw);
            synchronized(session){
                if(!scope.equals(auth.resolve(session,authentication)))throw AssistantAuthorization.denied();
                var order=orderResult.get();
                return memory.complete(lease,input.message(),answer,nextState.get(),
                    order==null||!raw.equals(answer)?null:order.pending(),order==null||!raw.equals(answer)?null:order.preview(),
                    cartResult.get()==null||!raw.equals(answer)?null:cartResult.get().preview(),
                    raw.equals(answer)?recommendationState:lease.recommendations());
            }
        }finally{memory.abort(lease);}
    }
    private vn.doancnpm.cart.application.CartViews.View currentCart(HttpSession session,Authentication authentication,
            AssistantAuthorization.Scope scope,HttpServletRequest request){
        CartSession.Owner owner;
        synchronized(session){
            if(!scope.equals(auth.resolve(session,authentication)))throw AssistantAuthorization.denied();
            owner=cartSession.owner(request,authentication,false);
        }
        return cartRead.current(owner);
    }
}
