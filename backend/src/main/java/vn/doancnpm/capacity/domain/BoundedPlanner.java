package vn.doancnpm.capacity.domain;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static vn.doancnpm.capacity.domain.PlannerModel.*;

/** Deterministic bounded backward greedy. A failed search is never a proof of global infeasibility. */
public final class BoundedPlanner {
    public record Allocation(String job,UUID needId,UUID resource,Instant from,Instant until,int units) {}
    public record Work(String job,UUID task,Instant start,Instant end) {}
    public record Pick(UUID lotId,Material material,String amount,Instant requiredUntil) {}
    /** Internal proof only; application returns a digest instead of these physical identities. */
    public record Search(Status status,Window window,List<Work> work,List<Allocation> allocations,List<Pick> picks,int steps) {
        public Search {work=List.copyOf(work);allocations=List.copyOf(allocations);picks=List.copyOf(picks);}
        @Override public String toString(){return "PlannerSearch["+status+", restricted]";}
    }
    private record Job(String id,Plan plan,Item item) {}
    private record Consumption(Material material,BigDecimal amount,Instant until) {}
    private static final class Limit extends RuntimeException {}
    private static final class Budget {
        int steps;final int max;Budget(int max){this.max=max;}
        void step(){if(steps==max)throw new Limit();steps++;}
        void charge(long work){if(work>max-steps)throw new Limit();steps+=(int)work;}
    }
    public Search search(Input input,List<Window> requested) {
        var budget=new Budget(input.bundle().policy().searchBudget());
        try{return search(input,bounded(requested,48),budget);}catch(Limit limit){return result(Status.SEARCH_LIMIT_REACHED,budget);}
        catch(PlannerProblem invalid){return result(Status.DATA_UNAVAILABLE,budget);}
    }
    private Search search(Input in,List<Window> requested,Budget budget) {
        var policy=in.bundle().policy();
        if(requested.isEmpty()||in.bundle().validFrom().isAfter(in.asOf())||!in.bundle().validUntil().isAfter(in.asOf()))return result(Status.DATA_UNAVAILABLE,budget);
        var windows=requested.stream().distinct().sorted(Comparator.comparing(Window::start)).toList();
        if(windows.size()!=requested.size())throw PlannerProblem.evidence();
        var jobs=new ArrayList<Job>();int totalTasks=0;
        for(var item:in.items()){
            budget.step();
            if(item.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE&&policy.p03()==null)return result(Status.POLICY_BLOCKED,budget);
            var plan=in.bundle().plans().stream().filter(p->p.signature().equals(item.signature())&&p.kind()==item.kind()).findFirst().orElse(null);
            if(plan==null)return result(Status.DATA_UNAVAILABLE,budget);
            if(plan.kind()==ProductKind.MADE_TO_ORDER_DRINK&&plan.freshnessSeconds()==null)return result(Status.POLICY_BLOCKED,budget);
            if(plan.kind()!=ProductKind.FINISHED_STOCK_CAKE&&item.recipe().isEmpty())return result(Status.DATA_UNAVAILABLE,budget);
            validateMapping(plan,item);
            for(int i=0;i<item.quantity();i++){
                budget.step();totalTasks+=plan.tasks().size();if(totalTasks>200)throw new Limit();
                jobs.add(new Job(plan.kind()+":"+plan.signature().variantId()+":"+jobs.size(),plan,item));
            }
        }
        jobs.sort(Comparator.comparingInt((Job j)->switch(j.plan.kind()){case SCHEDULED_CUSTOM_CAKE->0;case FINISHED_STOCK_CAKE->1;case MADE_TO_ORDER_DRINK->2;}).thenComparing(Job::id));
        for(var material:materials(in.bundle(),in.items())){
            var coverage=in.bundle().stockCoverage().stream().filter(c->c.material().equals(material)).findFirst().orElseThrow(PlannerProblem::evidence);
            if(coverage.from().isAfter(in.horizonFrom())||coverage.until().isBefore(in.horizonUntil()))throw PlannerProblem.evidence();
        }
        var resources=new TreeMap<UUID,Resource>(Comparator.comparing(UUID::toString));in.resources().forEach(r->resources.put(r.id(),r));
        var needs=new ArrayList<>(policy.handoff());jobs.forEach(j->j.plan.tasks().forEach(t->needs.addAll(t.needs())));
        for(var need:needs)for(UUID id:need.candidates()){
            budget.step();var resource=resources.get(id);
            var certificate=in.bundle().resources().stream().filter(r->r.resourceId().equals(id)).findFirst().orElseThrow(PlannerProblem::evidence);
            if(resource==null||resource.kind()!=need.kind()||certificate.kind()!=resource.kind()||certificate.units()!=resource.units())throw PlannerProblem.evidence();
            if(!covered(resource.capacity(),in.horizonFrom(),in.horizonUntil()))throw PlannerProblem.evidence();
        }
        int candidates=0;
        for(var window:windows){
            if(candidates++==policy.maxCandidates())throw new Limit();budget.step();
            if(window.start().isBefore(in.horizonFrom())||window.end().isAfter(in.horizonUntil())||window.end().isAfter(in.bundle().validUntil()))throw PlannerProblem.evidence();
            var local=window.start().atZone(ZONE);var end=window.end().atZone(ZONE);
            if(!local.toLocalDate().equals(end.toLocalDate())||local.toLocalTime().isBefore(LocalTime.of(8,0))||end.toLocalTime().isAfter(LocalTime.of(20,0)))continue;
            if(!covered(in.service(),window.start(),window.end()))throw PlannerProblem.evidence();
            if(!positive(in.service(),window.start(),window.end(),1))continue;
            if(jobs.stream().anyMatch(j->j.plan.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE)&&window.start().isBefore(policy.p03().anchorAt().plusSeconds(86400)))continue;
            var allocations=new ArrayList<Allocation>();var work=new ArrayList<Work>();var consumptions=new ArrayList<Consumption>();
            var handoffBindings=new HashMap<UUID,UUID>();
            if(!reserve("HANDOFF",policy.handoff(),window.start(),resources,allocations,handoffBindings,budget))continue;
            boolean feasible=true;
            for(var job:jobs){
                var done=new HashMap<UUID,Work>();var continuity=new HashMap<UUID,UUID>();
                var tasks=new ArrayList<>(topological(job.plan.tasks()));Collections.reverse(tasks);
                Instant release=max(in.asOf(),max(in.horizonFrom(),policy.productionNotBefore()));
                if(job.plan.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE)release=max(release,policy.p03().releasedAt());
                for(var task:tasks){
                    Instant latest=window.start(),earliestEnd=release;
                    for(var successor:job.plan.tasks())for(var edge:successor.predecessors())if(edge.predecessor().equals(task.id())){
                        var next=done.get(successor.id());if(next==null)throw PlannerProblem.evidence();
                        latest=min(latest,next.start());if(edge.maxWaitSeconds()!=null)earliestEnd=max(earliestEnd,next.start().minusSeconds(edge.maxWaitSeconds()));
                    }
                    Work chosen=null;
                    for(Instant start=latest.minusSeconds(task.durationSeconds());!start.isBefore(release)&&!start.plusSeconds(task.durationSeconds()).isBefore(earliestEnd);start=start.minusSeconds(policy.searchStepSeconds())){
                        budget.step();int checkpoint=allocations.size();var previous=new HashMap<>(continuity);
                        if(reserve(job.id,task.needs(),start,resources,allocations,continuity,budget)){
                            chosen=new Work(job.id,task.id(),start,start.plusSeconds(task.durationSeconds()));break;
                        }
                        allocations.subList(checkpoint,allocations.size()).clear();continuity.clear();continuity.putAll(previous);
                    }
                    if(chosen==null){feasible=false;break;}done.put(task.id(),chosen);work.add(chosen);
                }
                if(!feasible)break;
                if(job.plan.kind()==ProductKind.MADE_TO_ORDER_DRINK){
                    Instant ready=done.values().stream().map(Work::end).max(Instant::compareTo).orElseThrow();
                    if(window.end().isAfter(ready.plusSeconds(job.plan.freshnessSeconds()))){feasible=false;break;}
                }
                addMaterials(in,job,done,window,consumptions,budget);
            }
            if(!feasible)continue;
            var picks=fefo(in,consumptions,budget);if(picks==null)continue;
            return new Search(Status.CANDIDATE_FOUND,window,work,allocations,picks,budget.steps);
        }
        return result(Status.NO_CANDIDATE_FOUND,budget);
    }
    private void validateMapping(Plan plan,Item item){
        for(var c:item.signature().choices())if(plan.supplements().stream().noneMatch(s->s.kind()==SelectionKind.OPTION&&s.selectionId().equals(c.valueId())))throw PlannerProblem.evidence();
        for(var text:item.signature().textGroups())if(plan.supplements().stream().noneMatch(s->s.kind()==SelectionKind.TEXT_PRESENT&&s.selectionId().equals(text)))throw PlannerProblem.evidence();
        if(plan.supplements().size()!=item.signature().choices().size()+item.signature().textGroups().size())throw PlannerProblem.evidence();
    }
    private boolean reserve(String job,List<Need> needs,Instant start,Map<UUID,Resource> resources,List<Allocation> allocations,Map<UUID,UUID> continuity,Budget budget){
        for(var need:needs){
            Instant from=start.plusSeconds(need.fromOffset()),until=start.plusSeconds(need.untilOffset());boolean found=false;
            for(UUID id:need.candidates()){
                budget.step();if(need.continuity()!=null&&continuity.containsKey(need.continuity())&&!continuity.get(need.continuity()).equals(id))continue;
                var resource=resources.get(id);budget.charge((long)need.skills().size()*resource.qualifications().size());
                if(!qualified(resource,need.skills(),from,until)||!fits(resource,from,until,need.units(),allocations,budget))continue;
                allocations.add(new Allocation(job,need.id(),id,from,until,need.units()));if(need.continuity()!=null)continuity.put(need.continuity(),id);found=true;break;
            }
            if(!found)return false;
        }
        return true;
    }
    private boolean qualified(Resource r,List<Skill> skills,Instant from,Instant until){
        for(var skill:skills)if(r.qualifications().stream().noneMatch(q->q.skillId().equals(skill.id())&&q.level()>=skill.level()&&!q.from().isAfter(from)&&!q.until().isBefore(until)))return false;
        return true;
    }
    private boolean fits(Resource r,Instant from,Instant until,int units,List<Allocation> allocations,Budget budget){
        // Charge a safe upper bound for all interval/occupancy scans before doing the work.
        long rows=(long)r.capacity().size()+r.occupied().size()+allocations.size()+1;budget.charge(rows*(2*rows+2));
        var points=points(r.capacity(),from,until);points.addAll(points(r.occupied(),from,until));
        for(var a:allocations)if(a.resource().equals(r.id())){if(a.from().isAfter(from)&&a.from().isBefore(until))points.add(a.from());if(a.until().isAfter(from)&&a.until().isBefore(until))points.add(a.until());}
        var sorted=new ArrayList<>(points);
        for(int i=0;i<sorted.size()-1;i++){
            Instant a=sorted.get(i),b=sorted.get(i+1);int capacity=at(r.capacity(),a,b),occupied=sum(r.occupied(),a,b);
            for(var prior:allocations)if(prior.resource().equals(r.id())&&!prior.from().isAfter(a)&&!prior.until().isBefore(b))occupied=Math.addExact(occupied,prior.units());
            if(capacity<0||occupied+units>capacity)return false;
        }
        return true;
    }
    public static boolean covered(List<Segment> segments,Instant from,Instant until){var p=new ArrayList<>(points(segments,from,until));for(int i=0;i<p.size()-1;i++)if(at(segments,p.get(i),p.get(i+1))<0)return false;return true;}
    public static boolean positive(List<Segment> segments,Instant from,Instant until,int required){var p=new ArrayList<>(points(segments,from,until));for(int i=0;i<p.size()-1;i++)if(at(segments,p.get(i),p.get(i+1))<required)return false;return true;}
    private static SortedSet<Instant> points(List<Segment> segments,Instant from,Instant until){var p=new TreeSet<Instant>();p.add(from);p.add(until);for(var s:segments){if(s.from().isAfter(from)&&s.from().isBefore(until))p.add(s.from());if(s.until().isAfter(from)&&s.until().isBefore(until))p.add(s.until());}return p;}
    private static int at(List<Segment> segments,Instant from,Instant until){return segments.stream().filter(s->!s.from().isAfter(from)&&!s.until().isBefore(until)).mapToInt(Segment::units).min().orElse(-1);}
    private static int sum(List<Segment> segments,Instant from,Instant until){return segments.stream().filter(s->!s.from().isAfter(from)&&!s.until().isBefore(until)).mapToInt(Segment::units).sum();}
    public static List<Material> materials(Bundle bundle,List<Item> items){
        var result=new HashSet<Material>();
        for(var item:items){
            var plan=bundle.plans().stream().filter(p->p.signature().equals(item.signature())&&p.kind()==item.kind()).findFirst().orElseThrow(PlannerProblem::evidence);
            if(item.kind()==ProductKind.FINISHED_STOCK_CAKE)result.add(finished(bundle,item.signature().variantId()));else item.recipe().forEach(l->result.add(l.material()));
            plan.baseUses().forEach(u->result.add(u.material()));plan.supplements().forEach(s->s.uses().forEach(u->result.add(u.material())));
        }
        if(result.size()>200)throw PlannerProblem.evidence();
        return result.stream().sorted(Comparator.comparing(m->m.kind()+":"+m.masterId()+":"+m.unitId())).toList();
    }
    private static Material finished(Bundle bundle,UUID variant){
        var candidates=bundle.stockCoverage().stream().map(StockCoverage::material).filter(m->m.kind()==MaterialKind.FINISHED&&m.masterId().equals(variant)).toList();
        if(candidates.size()!=1)throw PlannerProblem.evidence();return candidates.getFirst();
    }
    private void addMaterials(Input input,Job job,Map<UUID,Work> done,Window window,List<Consumption> uses,Budget budget){
        if(job.plan.kind()!=ProductKind.FINISHED_STOCK_CAKE){
            var task=done.get(job.plan.recipeTaskId());for(var line:job.item.recipe())add(uses,line.material(),quantity(line.quantity()),task.end(),budget);
        }else{
            add(uses,finished(input.bundle(),job.plan.signature().variantId()),BigDecimal.ONE,window.end(),budget);
        }
        for(var use:job.plan.baseUses())add(uses,use.material(),quantity(use.amount()),done.get(use.taskId()).end(),budget);
        for(var supplement:job.plan.supplements()){
            int count=supplement.kind()==SelectionKind.TEXT_PRESENT?1:job.item.signature().choices().stream().filter(c->c.valueId().equals(supplement.selectionId())).findFirst().orElseThrow().quantity();
            for(var use:supplement.uses())add(uses,use.material(),exact(quantity(use.amount()).multiply(BigDecimal.valueOf(count))),done.get(use.taskId()).end(),budget);
        }
    }
    private void add(List<Consumption> uses,Material material,BigDecimal amount,Instant until,Budget budget){budget.step();if(uses.size()==1000)throw new Limit();uses.add(new Consumption(material,exact(amount),until));}
    private List<Pick> fefo(Input input,List<Consumption> raw,Budget budget){
        var uses=new ArrayList<Consumption>();var totals=new HashMap<Material,BigDecimal>();
        for(var use:raw){
            Material material=use.material();
            Material key=material;var coverage=input.bundle().stockCoverage().stream().filter(c->c.material().equals(key)).findFirst().orElseThrow(PlannerProblem::evidence);
            if(coverage.from().isAfter(input.horizonFrom())||coverage.until().isBefore(input.horizonUntil()))throw PlannerProblem.evidence();
            totals.merge(material,use.amount(),(a,b)->exact(a.add(b)));uses.add(new Consumption(material,use.amount(),use.until()));
        }
        uses.sort(Comparator.comparing(Consumption::until).thenComparing(u->u.material().kind()+":"+u.material().masterId()+":"+u.material().unitId()));
        var lots=input.lots().stream().sorted(Comparator.comparing(Lot::expiresAt).thenComparing(l->l.id().toString())).toList();
        var remaining=new HashMap<UUID,BigDecimal>();lots.forEach(l->remaining.put(l.id(),quantity(l.remaining())));var picks=new ArrayList<Pick>();
        for(var use:uses){
            BigDecimal demand=use.amount();
            for(var lot:lots){
                budget.step();if(!lot.material().equals(use.material())||!lot.usable()||!lot.expiresAt().isAfter(use.until())||!lot.qcUntil().isAfter(use.until()))continue;
                BigDecimal taken=remaining.get(lot.id()).min(demand);if(taken.signum()>0){remaining.put(lot.id(),remaining.get(lot.id()).subtract(taken));demand=demand.subtract(taken);picks.add(new Pick(lot.id(),lot.material(),plain(taken),use.until()));}
                if(demand.signum()==0)break;
            }
            if(demand.signum()!=0)return null;
        }
        return List.copyOf(picks);
    }
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
    private static Instant max(Instant a,Instant b){return a.isAfter(b)?a:b;}
    private Search result(Status status,Budget budget){return new Search(status,null,List.of(),List.of(),List.of(),budget.steps);}
}
