package com.hmjai.knowledge;

import com.hmjai.Cancellation;
import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebSearchServiceTest {
    private final Actor user=new Actor(UUID.randomUUID(),"person","USER");
    @Test void offlineAndAssistedWithApprovedEvidenceNeverReachInternet() {
        var count=new AtomicInteger();
        var fetcher=new WebFetcher((uri,host,deadline)->{ count.incrementAndGet();throw new java.io.IOException("offline fixture"); });
        var settings=mock(WebSettings.class);
        when(settings.get()).thenReturn(enabled());
        var service=new WebSearchService(settings,mock(WebRepository.class),new WebSearchProvider(fetcher),fetcher);
        var cancellation=new Cancellation();
        try {
            assertThat(service.prepare("news",null,"OFFLINE",user,"127.0.0.1",UUID.randomUUID(),cancellation,false).internetUsed()).isFalse();
            assertThat(service.prepare("news",null,"ONLINE_ASSISTED",user,"127.0.0.1",UUID.randomUUID(),cancellation,true).outcome()).isEqualTo("NOT_NEEDED");
            assertThat(count).hasValue(0);
        } finally { cancellation.release(); }
    }
    @Test void onlineFetchesAtMostThreeDistinctHostsAndSavesPendingEvidence() {
        var urls=new ArrayList<String>();
        var fetcher=new WebFetcher((uri,host,deadline)-> {
            synchronized(urls) { urls.add(uri.toString()); }
            String body=host.equals("html.duckduckgo.com")?"<a class=result__a href='https://one.org/a'>1</a><a class=result__a href='https://one.org/b'>2</a><a class=result__a href='https://two.org/a'>3</a><a class=result__a href='https://three.org/a'>4</a><a class=result__a href='https://four.org/a'>5</a>":"<title>Page</title><main>Public page evidence for this topic.</main>";
            return new PageTransport.Response(200,Map.of("content-type","text/html"),body.getBytes());
        });
        var settings=mock(WebSettings.class);when(settings.get()).thenReturn(enabled());
        var repository=mock(WebRepository.class);
        when(repository.saveCandidate(any(),any(),anyString(),anyString(),anyString(),any())).thenAnswer(invocation->new WebRepository.WebRevision(UUID.randomUUID(),UUID.randomUUID(),invocation.getArgument(2),invocation.getArgument(3),Instant.now(),"hash","PENDING",invocation.getArgument(4),1));
        var service=new WebSearchService(settings,repository,new WebSearchProvider(fetcher),fetcher);
        var cancellation=new Cancellation();
        try {
            var result=service.prepare("topic",null,"ONLINE",user,"127.0.0.1",UUID.randomUUID(),cancellation,false);
            assertThat(result.outcome()).isEqualTo("SUCCESS");
            assertThat(result.evidenceStatus()).isEqualTo("PENDING");
            assertThat(result.revisionIds()).hasSize(3);
            assertThat(result.text()).hasSizeLessThanOrEqualTo(6500);
            assertThat(urls).hasSize(4).noneMatch(url->url.contains("one.org/b") || url.contains("four.org"));
        } finally { cancellation.release(); }
    }
    @Test void rateLimiterProtectsGuestIdentityAndSecondaryIp() {
        var admission=new WebAdmission();
        var guest=new Actor(UUID.randomUUID(),"guest","GUEST",true);
        var config=new WebSettings.Config(true,true,List.of("BING"),List.of(),2,1,600,20,60);
        try(var ignored=admission.enter(guest,"shared-ip",config)) { }
        assertThatThrownBy(()->admission.enter(guest,"other-ip",config)).isInstanceOf(ApiException.class).extracting("status").isEqualTo(429);
        assertThatThrownBy(()->admission.enter(new Actor(UUID.randomUUID(),"guest2","GUEST",true),"shared-ip",config)).isInstanceOf(ApiException.class);
    }
    @Test void pageFetchesOverlapWithinConfiguredParallelism() {
        var together=new CountDownLatch(2);
        var fetcher=new WebFetcher((uri,host,deadline)-> {
            String body;
            if(host.equals("html.duckduckgo.com")) body="<a class=result__a href='https://one.org/a'>1</a><a class=result__a href='https://two.org/a'>2</a>";
            else {
                together.countDown();
                try { if(!together.await(2,TimeUnit.SECONDS)) throw new java.io.IOException("Pages did not overlap"); }
                catch(InterruptedException interrupted) { throw new java.io.IOException(interrupted); }
                body="<main>Concurrent public page content.</main>";
            }
            return new PageTransport.Response(200,Map.of("content-type","text/html"),body.getBytes());
        });
        var settings=mock(WebSettings.class);when(settings.get()).thenReturn(enabled());
        var repository=mock(WebRepository.class);
        when(repository.saveCandidate(any(),any(),anyString(),anyString(),anyString(),any())).thenAnswer(invocation->new WebRepository.WebRevision(UUID.randomUUID(),UUID.randomUUID(),invocation.getArgument(2),"Page",Instant.now(),"hash","PENDING",invocation.getArgument(4),1));
        var cancellation=new Cancellation();
        try {
            var result=new WebSearchService(settings,repository,new WebSearchProvider(fetcher),fetcher).prepare("topic",null,"ONLINE",user,"ip",UUID.randomUUID(),cancellation,false);
            assertThat(result.revisionIds()).hasSize(2);
        } finally { cancellation.release(); }
    }
    @Test void assistedFollowupIncludesOriginScopedPendingCandidate() {
        var settings=mock(WebSettings.class);when(settings.get()).thenReturn(enabled());
        var repository=mock(WebRepository.class);
        UUID conversation=UUID.randomUUID(),revision=UUID.randomUUID();
        when(repository.contextCandidates(user.id(),conversation,"followup",3)).thenReturn(List.of(new WebRepository.WebRevision(revision,UUID.randomUUID(),"https://example.org/","Saved",Instant.now(),"hash","PENDING","Earlier pending conversation evidence",1)));
        var fetcher=new WebFetcher((uri,host,deadline)->{ throw new java.io.IOException("Search unavailable"); });
        var cancellation=new Cancellation();
        try {
            var result=new WebSearchService(settings,repository,new WebSearchProvider(fetcher),fetcher).prepare("followup",null,"ONLINE_ASSISTED",user,"ip",conversation,cancellation,true);
            assertThat(result.revisionIds()).containsExactly(revision);
            assertThat(result.internetUsed()).isFalse();
            assertThat(result.outcome()).isEqualTo("REUSED");
            assertThat(result.evidenceStatus()).isEqualTo("PENDING");
        } finally { cancellation.release(); }
    }
    @Test void assistedSearchFailureRetainsScopedEvidenceAndReportsFailedAcquisition() {
        var settings=mock(WebSettings.class);when(settings.get()).thenReturn(enabled());
        var repository=mock(WebRepository.class);
        UUID conversation=UUID.randomUUID(),revision=UUID.randomUUID();
        when(repository.contextCandidates(user.id(),conversation,"followup",3)).thenReturn(List.of(new WebRepository.WebRevision(revision,UUID.randomUUID(),"https://example.org/","Saved",Instant.now(),"hash","PENDING","Earlier pending conversation evidence",1)));
        var fetcher=new WebFetcher((uri,host,deadline)->{ throw new java.io.IOException("Search unavailable"); });
        var cancellation=new Cancellation();
        try {
            var result=new WebSearchService(settings,repository,new WebSearchProvider(fetcher),fetcher).prepare("followup",null,"ONLINE_ASSISTED",user,"ip",conversation,cancellation,false);
            assertThat(result.outcome()).isEqualTo("FAILURE");
            assertThat(result.text()).contains("Public web acquisition failed", "Earlier pending conversation evidence");
            assertThat(result.text()).hasSizeLessThanOrEqualTo(6500);
            assertThat(result.revisionIds()).containsExactly(revision);
            assertThat(result.internetUsed()).isTrue();
            assertThat(result.evidenceStatus()).isEqualTo("PENDING");
        } finally { cancellation.release(); }
    }
    @Test void failedSearchWithSuccessfulExplicitPageReportsPageEvidenceAndSearchLimitation() {
        var settings=mock(WebSettings.class);when(settings.get()).thenReturn(enabled());
        var repository=mock(WebRepository.class);
        UUID revision=UUID.randomUUID();
        when(repository.saveCandidate(any(),any(),anyString(),anyString(),anyString(),any())).thenAnswer(invocation->new WebRepository.WebRevision(revision,UUID.randomUUID(),invocation.getArgument(2),"Page",Instant.now(),"hash","PENDING",invocation.getArgument(4),1));
        SearchProvider provider=(query,deadline,order,blocked)->new SearchProvider.Results(List.of(),"FAILURE","BING");
        var fetcher=new WebFetcher((uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type","text/html"),"<main>Fresh explicit page evidence.</main>".getBytes()));
        var cancellation=new Cancellation();
        try {
            var result=new WebSearchService(settings,repository,provider,fetcher).prepare("Find news at https://example.org/article",null,"ONLINE",user,"ip",UUID.randomUUID(),cancellation,false);
            assertThat(result.outcome()).isEqualTo("PAGES_ONLY_FAILURE");
            assertThat(result.text()).contains("Public web search failed", "Fresh explicit page evidence.","Fetched page evidence remains available");
            assertThat(result.text()).hasSizeLessThanOrEqualTo(6500);
            assertThat(result.revisionIds()).containsExactly(revision);
            assertThat(result.internetUsed()).isTrue();
        } finally { cancellation.release(); }
    }
    @Test void saturationRejectsImmediatelyAndReleasesCapacity() {
        var admission=new WebAdmission();var config=new WebSettings.Config(true,true,List.of("BING"),List.of(),1,10,600,20,60);
        try(var permit=admission.enter(user,"ip",config)) {
            assertThatThrownBy(()->admission.enter(user,"ip",config)).isInstanceOf(ApiException.class).extracting("status").isEqualTo(429);
        }
        try(var permit=admission.enter(user,"ip",config)) { assertThat(permit).isNotNull(); }
    }
    @Test void cancelledNetworkTaskRetainsGlobalCapacityUntilItActuallyExits() throws Exception {
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var fetcher=new WebFetcher((uri,host,deadline)-> {
            entered.countDown();
            while(release.getCount()>0) {
                try { release.await(50,TimeUnit.MILLISECONDS); }
                catch(InterruptedException ignored) { /* Simulate a socket read that cannot stop immediately. */ }
            }
            throw new java.io.IOException("fixture completed");
        });
        var settings=mock(WebSettings.class);
        when(settings.get()).thenReturn(new WebSettings.Config(true,true,List.of("BING"),List.of(),1,10,600,20,60));
        var service=new WebSearchService(settings,mock(WebRepository.class),new WebSearchProvider(fetcher),fetcher);
        var cancellation=new Cancellation();
        var second=new Cancellation();
        var request=CompletableFuture.supplyAsync(()->service.prepare("topic",null,"ONLINE",user,"ip",UUID.randomUUID(),cancellation,false));
        try {
            assertThat(entered.await(3,TimeUnit.SECONDS)).isTrue();
            cancellation.cancel();
            assertThatThrownBy(()->request.get(3,TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
            assertThatThrownBy(()->service.prepare("topic",null,"ONLINE",user,"ip",UUID.randomUUID(),second,false))
                .isInstanceOf(ApiException.class).extracting("status").isEqualTo(429);
        } finally { release.countDown();cancellation.release();second.release(); }
    }
    private WebSettings.Config enabled() { return new WebSettings.Config(true,true,List.of("DUCKDUCKGO","BING"),List.of(),2,10,600,20,60); }
}
