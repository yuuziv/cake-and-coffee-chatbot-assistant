package vn.doancnpm.mvp;

import java.time.LocalDate;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.assistant.OllamaAssistant;
import vn.doancnpm.identity.security.LoginRateLimiter;

/** Owner-only exports and permission-scoped AI prioritization, with no write tools. */
@RestController
@RequestMapping("/api/v1/backoffice")
public class OwnerToolsController {
    private final OwnerAccountingService service;
    private final OperationsAdviceService operations;
    private final OllamaAssistant ollama;
    private final LoginRateLimiter limiter;
    record Task(String label,String href) {}
    private static final Map<String,Task> TASKS = Map.ofEntries(
        Map.entry("exception",new Task("Đối soát đơn đã thu tiền nhưng giao thất bại","/backoffice/orders")),
        Map.entry("quote",new Task("Kiểm tra địa chỉ, phường/xã và điểm giao trước khi báo phí","/staff/order-requests")),
        Map.entry("intake",new Task("Xem yêu cầu đang chờ tiếp nhận","/staff/order-requests")),
        Map.entry("payment",new Task("Theo dõi đơn chờ thanh toán","/backoffice/orders")),
        Map.entry("preparation",new Task("Đối chiếu món, tùy chọn và số lượng trước khi chế biến","/backoffice/orders")),
        Map.entry("handoff",new Task("Đối chiếu đơn và kiểm tra đóng gói trước khi bàn giao","/backoffice/orders")),
        Map.entry("delivery",new Task("Kiểm tra đơn được giao và số COD trước khi khởi hành","/backoffice/work")),
        Map.entry("booking",new Task("Xem lượt đặt bàn trong 2 giờ tới","/backoffice/reservations")),
        Map.entry("seated",new Task("Theo dõi bàn đang phục vụ","/backoffice/reservations")),
        Map.entry("variants",new Task("Kiểm tra sản phẩm chưa có biến thể hoạt động","/manager/products")),
        Map.entry("images",new Task("Kiểm tra sản phẩm đang bán chưa có ảnh","/manager/products")),
        Map.entry("recipes",new Task("Kiểm tra biến thể đồ uống chưa có công thức đã phát hành","/manager/products")),
        Map.entry("stock_low",new Task("Kiểm tra nguyên liệu dưới ngưỡng tồn khả dụng","/backoffice/inventory")),
        Map.entry("stock_expiry",new Task("Kiểm tra lô còn hàng và sẽ hết hạn trong 48 giờ","/backoffice/inventory")));

    public OwnerToolsController(OwnerAccountingService service,OperationsAdviceService operations,OllamaAssistant ollama,LoginRateLimiter limiter) {
        this.service=service;
        this.operations=operations;
        this.ollama=ollama;
        this.limiter=limiter;
    }

    @GetMapping("/accounting-export")
    public ResponseEntity<byte[]> export(Authentication auth, @RequestParam LocalDate from, @RequestParam LocalDate through,
            @RequestParam(defaultValue="zip") String format,
            @RequestParam(defaultValue="sales,stock,exceptions,sandbox") List<String> groups) {
        byte[] data=service.export(auth,from,through,format,groups);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"cafe-accounting-"+from+"-"+through+"."+format+"\"")
                .contentType(MediaType.parseMediaType("xlsx".equals(format)?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"application/zip")).body(data);
    }

    record Recommendation(String code,String label,long count,String href) {}
    record Advice(String source,List<Recommendation> recommendations,OperationsAdviceService.Revenue revenue,String codVnd) {}

    @PostMapping("/operations-advice")
    public ResponseEntity<Advice> advice(Authentication auth,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate through) {
        var before=operations.snapshot(auth,from,through);
        String selected=null;
        if (before.counts().values().stream().anyMatch(n->n>0) && ollama.enabled()
                && limiter.acquire("backoffice-operations-advice",before.actor().toString(),before.actor().toString())) {
            try {
                selected=ollama.operationsPriority(before.counts());
            } catch (RuntimeException unavailable) {
                // Operational work and manual recommendations remain available.
            }
        }
        // Inference is outside the transaction. Revalidate current authority and facts.
        var after=operations.snapshot(auth,from,through);
        if (!before.equals(after) || !eligible(selected,after.counts())) selected=null;
        var suggestions=new ArrayList<Recommendation>();
        if (selected!=null) suggestions.add(recommendation(selected,after.counts().get(selected),after.revenue()!=null));
        for (var e:after.counts().entrySet()) {
            if (e.getValue()>0 && !e.getKey().equals(selected))
                suggestions.add(recommendation(e.getKey(),e.getValue(),after.revenue()!=null));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Advice(selected==null?"RULES":"AI_LOCAL",List.copyOf(suggestions),after.revenue(),after.codVnd()));
    }

    private static Recommendation recommendation(String code,long count,boolean owner) {
        Task task=TASKS.get(code);
        String href=owner&&Set.of("quote","intake").contains(code)?"/backoffice/orders":task.href();
        return new Recommendation(code,task.label(),count,href);
    }

    static boolean eligible(String selected,Map<String,Long> counts) {
        return selected!=null && TASKS.containsKey(selected) && counts.getOrDefault(selected,0L)>0;
    }
}
