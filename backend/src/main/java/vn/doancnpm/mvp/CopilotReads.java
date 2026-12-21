package vn.doancnpm.mvp;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.identity.infrastructure.UserRepository;
import vn.doancnpm.identity.security.IdentityPrincipal;
import vn.doancnpm.orderrequest.ManualDeliveryInquiryService;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CopilotReads {
    enum Route { HOME, NEWS, ARTICLE, COMPOSE, INVENTORY, WORK, ORDERS, TABLES, REPORTS, POS, PRODUCT, CATALOG, INQUIRIES }
    record Scope(UUID actor, UUID shop, long epoch, Set<Route> routes, boolean delivery, boolean processing) {}
    private final BackofficeService office;
    private final IdentityWriteFence identity;
    private final UserRepository users;
    private final OperationsAdviceService operations;
    private final MvpCafeService cafe;
    private final MvpInventoryReviewService inventory;
    private final MvpReportService reports;
    private final TableService tables;
    private final ManualDeliveryInquiryService inquiries;

    CopilotReads(BackofficeService office,IdentityWriteFence identity,UserRepository users,OperationsAdviceService operations,
                 MvpCafeService cafe,MvpInventoryReviewService inventory,MvpReportService reports,TableService tables,ManualDeliveryInquiryService inquiries) {
        this.office=office;this.identity=identity;this.users=users;this.operations=operations;
        this.cafe=cafe;this.inventory=inventory;this.reports=reports;this.tables=tables;this.inquiries=inquiries;
    }

    @Transactional
    public Scope scope(Authentication auth) {
        UUID actor=identity.actor(auth);
        final Map<String,Object> context;
        try { context=office.context(auth); }
        catch(MvpProblem failure) {
            if(failure.status()==404)throw denied();
            throw failure;
        }
        var roles=users.findById(actor).orElseThrow(CopilotReads::denied)
            .getRoles().stream().map(role->role.getCode()).collect(java.util.stream.Collectors.toSet());
        boolean owner=flag(context,"owner"), manager=flag(context,"manager");
        if (roles.contains("SYSTEM_ADMIN") || !owner && roles.contains("CUSTOMER")) throw denied();
        var capabilities=(Map<?,?>)context.get("capabilities");
        boolean canRead=identity.normalPermission(actor,"ORDER_STORE_READ");
        boolean accept=flag(capabilities,"can_accept"), cash=flag(capabilities,"can_cash"), queue=flag(capabilities,"can_manage_queue");
        boolean prepare=flag(capabilities,"can_prepare"), handoff=flag(capabilities,"can_handover"), delivery=flag(capabilities,"can_deliver");
        boolean processing=canRead&&(accept||cash||queue)||prepare||handoff;
        boolean stock=flag(capabilities,"can_stock_read")||flag(capabilities,"can_stock_write");
        boolean catalog=flag(context,"catalog"), pos=flag(context,"pos");
        if (!(owner||manager||processing||delivery||stock||catalog||pos)) throw denied();
        var routes=EnumSet.of(Route.HOME,Route.PRODUCT,Route.CATALOG);
        if(owner)routes.addAll(EnumSet.of(Route.NEWS,Route.ARTICLE,Route.COMPOSE,Route.REPORTS));
        if(owner||stock)routes.add(Route.INVENTORY);
        if(!owner&&(processing||delivery))routes.add(Route.WORK);
        if(owner||processing)routes.add(Route.ORDERS);
        if(owner||canRead&&(accept||queue||cash))routes.add(Route.TABLES);
        if(pos)routes.add(Route.POS);
        if(owner||manager||canRead&&(accept||flag(capabilities,"can_decline")))routes.add(Route.INQUIRIES);
        return new Scope(actor,(UUID)context.get("storeId"),((IdentityPrincipal)auth.getPrincipal()).securityEpoch(),
            Set.copyOf(routes),delivery,processing);
    }

    List<Map<String,Object>> tableRows(Authentication auth,String term,UUID reference) {
        return list(tables.board(auth,0,6,term,"","",reference).get("tables"));
    }

    List<ManualDeliveryInquiryService.CopilotInquiry> inquiries(Authentication auth,UUID reference) {
        return inquiries.copilotInquiries(auth,reference);
    }

    Map<String,Long> counts(Authentication auth) { return operations.snapshot(auth,null,null).counts(); }

    List<Map<String,Object>> queue(Authentication auth, Scope scope, boolean delivery) {
        if(delivery) {
            if(!scope.delivery())throw denied();
            return cafe.deliveryOrders(auth);
        }
        if(scope.routes().contains(Route.REPORTS)) {
            return list(office.supervision(auth).get("orders"));
        }
        if(!scope.processing())throw denied();
        return cafe.processingOrders(auth);
    }

    List<Map<String,Object>> lowStock(Authentication auth,Scope scope) {
        require(scope,Route.INVENTORY);
        return scope.routes().contains(Route.REPORTS) ? list(office.supervision(auth).get("inventory"))
            : list(inventory.alerts(auth,0,20).get("items"));
    }

    Map<String,Object> revenue(Authentication auth,Scope scope,String period) {
        require(scope,Route.REPORTS);
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        LocalDate from=switch(period){
            case "week"->today.with(java.time.DayOfWeek.MONDAY);
            case "month"->today.withDayOfMonth(1);
            default->today;
        };
        return reports.report(auth,from.toString(),today.toString(),1);
    }

    static void require(Scope scope,Route route) {if(!scope.routes().contains(route))throw denied();}
    static AccessDeniedException denied() {return new AccessDeniedException("Current business authority required");}
    static boolean flag(Map<?,?> value,String field) {return Boolean.TRUE.equals(value.get(field));}
    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> list(Object value) {return value instanceof List<?> list?(List<Map<String,Object>>)list:List.of();}
}
