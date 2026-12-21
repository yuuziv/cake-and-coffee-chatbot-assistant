package vn.doancnpm.resources.application;

import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;
import vn.doancnpm.resources.domain.*;
import vn.doancnpm.resources.domain.ResourceCommand.ReadRequest;
import vn.doancnpm.resources.domain.ResourceCommand.Segment;
import vn.doancnpm.resources.infrastructure.ResourceStore;
import static vn.doancnpm.resources.infrastructure.ResourceStore.*;

/** Called only within ResourceCore's single nonlocking RR session. No admission or booking inference. */
@Component
public class ResourceProjection {
    private final ResourceStore store;
    public ResourceProjection(ResourceStore store){this.store=store;}
    public ResourceViews.Availability read(UUID scope,Instant asOf,ReadRequest request){
        var result=new ArrayList<ResourceViews.Resource>();int size=0;
        for(UUID id:request.resources()){
            var resource=readOne(scope,id,asOf,request);size+=resource.segments().size()+resource.qualifications().size();
            if(size>1000)throw ResourceProblem.invalid();result.add(resource);
        }
        return new ResourceViews.Availability("1",asOf,result,false,"ELIGIBILITY_ONLY");
    }
    private ResourceViews.Resource readOne(UUID scope,UUID id,Instant asOf,ReadRequest request){
        var root=store.resource(id,scope);boolean staff="STAFF".equals(root.get("kind"));UUID qualification=(UUID)root.get("qualification_version_id");
        var calendars=Arrays.asList(store.calendar(scope,"SERVICE",null),store.calendar(scope,"PRODUCTION",null),store.calendar(scope,ResourceCore.localKind((String)root.get("kind")),id));
        var versions=calendars.stream().filter(Objects::nonNull).map(c->(UUID)c.publication().get("id")).toList();
        var qualificationRows=staff?store.qualifications(id,scope):List.<Map<String,Object>>of();
        var qualifications=new ArrayList<ResourceViews.Qualification>();
        if(qualificationRows!=null)for(var q:qualificationRows){
            Instant start=time(q.get("valid_from")),end=time(q.get("valid_until"));
            if(start.isBefore(request.until())&&end.isAfter(request.from()))qualifications.add(new ResourceViews.Qualification((UUID)q.get("skill_ref"),q.get("level").toString(),start,end));
        }
        if(Boolean.TRUE.equals(root.get("frozen")))return view(root,versions,qualification,"FROZEN",zero(request),qualifications);
        String account=staff?store.accountState(id,scope):"CURRENT";
        if(account.equals("INELIGIBLE")||!request.until().isAfter(asOf))return view(root,versions,qualification,"INELIGIBLE",zero(request),qualifications);
        if(account.equals("UNKNOWN")||staff&&qualificationRows==null||store.occupancy(id,scope,request.from(),request.until())==null)return view(root,versions,qualification,"UNKNOWN",List.of(),qualifications);
        for(var c:calendars)if(c==null||time(c.publication().get("effective_from")).isAfter(request.from())||time(c.publication().get("effective_until")).isBefore(request.until()))return view(root,versions,qualification,"UNKNOWN",List.of(),qualifications);
        var sources=new ArrayList<List<Segment>>();for(var c:calendars)sources.add(c.segments());
        if(staff){
            var qsegments=new ArrayList<Segment>();for(var q:qualifications)qsegments.add(new Segment(q.validFrom(),q.validUntil(),1,"OPEN",q.skillRef()));
            sources.add(qsegments);
        }
        var points=new ArrayList<>(CalendarMath.boundaries(request.from(),request.until(),sources,true));
        var segments=new ArrayList<ResourceViews.Segment>();boolean positive=false;
        for(int i=0;i<points.size()-1;i++){
            Instant a=points.get(i),b=points.get(i+1);var service=CalendarMath.at(calendars.get(0).segments(),a,b);
            var production=CalendarMath.at(calendars.get(1).segments(),a,b);var local=CalendarMath.at(calendars.get(2).segments(),a,b);
            if(service==null||production==null||local==null)return view(root,versions,qualification,"UNKNOWN",List.of(),qualifications);
            int units=service.units()>0&&production.units()>0?local.units():0;
            if(staff&&qualifications.stream().noneMatch(q->!q.validFrom().isAfter(a)&&!q.validUntil().isBefore(b)))units=0;
            positive|=units>0;segments.add(new ResourceViews.Segment(a,b,Integer.toString(units)));
            if(segments.size()+qualifications.size()>1000)throw ResourceProblem.invalid();
        }
        return view(root,versions,qualification,positive?"ELIGIBLE":"INELIGIBLE",segments,qualifications);
    }
    private List<ResourceViews.Segment> zero(ReadRequest request){
        var points=new ArrayList<>(CalendarMath.boundaries(request.from(),request.until(),List.of(),true));var result=new ArrayList<ResourceViews.Segment>();
        for(int i=0;i<points.size()-1;i++)result.add(new ResourceViews.Segment(points.get(i),points.get(i+1),"0"));return result;
    }
    private ResourceViews.Resource view(Map<String,Object> root,List<UUID> calendars,UUID qualification,String state,List<ResourceViews.Segment> segments,List<ResourceViews.Qualification> qualifications){
        return new ResourceViews.Resource((UUID)root.get("id"),root.get("version").toString(),calendars,qualification,state,segments,qualifications);
    }
}
