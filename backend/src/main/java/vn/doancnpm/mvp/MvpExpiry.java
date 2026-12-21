package vn.doancnpm.mvp;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;
@Configuration @EnableScheduling
public class MvpExpiry {
 private final MvpCafeService service;
 public MvpExpiry(MvpCafeService service){this.service=service;}
 @Scheduled(fixedDelay=30000,initialDelay=30000) public void releaseExpired(){try{service.expireAll();}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(MvpExpiry.class).warn("MVP expiry deferred: {}",e.getClass().getSimpleName());}}
}
