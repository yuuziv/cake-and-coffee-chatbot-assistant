package vn.doancnpm.operations.api;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.reports.OwnerReports;
@RestController
@ConditionalOnProperty(name="reports.demo-http.enabled",havingValue="true")
@RequestMapping("/api/v1/owner/reports")
public class OwnerReportsController {
    private final OwnerReports reports;
    public OwnerReportsController(OwnerReports reports,Environment env){this.reports=reports;new OperationsDemoBoundary(env);}
    @GetMapping public ResponseEntity<OwnerReports.Snapshot> read(Authentication auth,@RequestParam LocalDate from,@RequestParam LocalDate through){return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(reports.snapshot(auth,from,through));}
    @GetMapping("/top-products")
    public ResponseEntity<OwnerReports.TopProducts> topProducts(Authentication auth,@RequestParam LocalDate from,
            @RequestParam LocalDate through,@RequestParam OwnerReports.TopMetric metric,@RequestParam(defaultValue="10") int limit,
            jakarta.servlet.http.HttpServletRequest request){
        for(var parameter:request.getParameterMap().entrySet())
            if(!java.util.Set.of("from","through","metric","limit").contains(parameter.getKey())||parameter.getValue().length!=1)
                throw new vn.doancnpm.payment.domain.PaymentProblem(vn.doancnpm.payment.domain.PaymentProblem.Code.INVALID_REQUEST);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(reports.topProducts(auth,from,through,metric,limit));
    }
}
