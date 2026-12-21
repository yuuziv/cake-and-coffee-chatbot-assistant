package vn.doancnpm.resources.domain;

import java.time.*;
import java.util.*;
import vn.doancnpm.resources.domain.ResourceCommand.Segment;

/** Finite exact interval algebra. Gaps stay missing; equal overlaps union, never sum. */
public final class CalendarMath {
    private CalendarMath(){}
    public static Segment at(List<Segment> segments,Instant start,Instant end){
        var applicable=segments.stream().filter(s->s.covers(start,end)).toList();
        if(applicable.isEmpty())return null;
        return applicable.stream().filter(Segment::closed).min(Comparator.comparing(Segment::kind).thenComparing(s->s.evidenceRef().toString()))
            .orElseGet(()->applicable.getFirst());
    }
    public static SortedSet<Instant> boundaries(Instant from,Instant until,Collection<List<Segment>> sources,boolean localMidnights){
        var points=new TreeSet<Instant>();points.add(from);points.add(until);
        for(var source:sources)for(var s:source){if(s.start().isAfter(from)&&s.start().isBefore(until))points.add(s.start());if(s.end().isAfter(from)&&s.end().isBefore(until))points.add(s.end());}
        if(localMidnights)for(var d=from.atZone(ResourceCommand.ZONE).toLocalDate().plusDays(1);!d.atStartOfDay(ResourceCommand.ZONE).toInstant().isAfter(until);d=d.plusDays(1))points.add(d.atStartOfDay(ResourceCommand.ZONE).toInstant());
        return points;
    }
    public static List<Segment> resolve(Instant from,Instant until,List<Segment> input,Instant coverageFrom,Instant coverageUntil,List<Segment> base){
        var points=boundaries(from,until,List.of(input,base),false);points.add(coverageFrom);points.add(coverageUntil);
        var sorted=new ArrayList<>(points);var result=new ArrayList<Segment>();
        for(int i=0;i<sorted.size()-1;i++){
            Instant a=sorted.get(i),b=sorted.get(i+1);Segment old=at(base,a,b),replacement=at(input,a,b);
            boolean covered=!a.isBefore(coverageFrom)&&!b.isAfter(coverageUntil);
            Segment selected=covered?(old!=null&&old.closed()?old:replacement):old;
            if(selected==null)continue;
            var next=new Segment(a,b,selected.units(),selected.kind(),selected.evidenceRef());
            if(!result.isEmpty()){
                var prior=result.getLast();
                if(prior.end().equals(a)&&prior.units()==next.units()&&prior.kind().equals(next.kind())&&prior.evidenceRef().equals(next.evidenceRef())){
                    result.set(result.size()-1,new Segment(prior.start(),b,prior.units(),prior.kind(),prior.evidenceRef()));continue;
                }
            }
            result.add(next);if(result.size()>100)throw ResourceProblem.invalid();
        }
        return List.copyOf(result);
    }
}
