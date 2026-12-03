package com.hmjai.knowledge;

import java.time.Instant;
import java.util.List;

/** Passive search results only; page acquisition and evidence publication remain separate. */
public interface SearchProvider {
    record Result(String url,String title) { }
    record Results(List<Result> results,String outcome,String provider) {
        public Results { results=List.copyOf(results); }
    }
    Results search(String query,Instant deadline,List<String> providerOrder,List<String> blockedDomains);
}
