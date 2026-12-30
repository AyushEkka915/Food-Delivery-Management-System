package com.fooddelivery.dto.delivery;

import java.util.List;

/** A bounded discovery page. A continuation token is advisory because pool eligibility is mutable. */
public record OpenPoolDiscoveryResponse(
        List<OpenPoolOrderResponse> content,
        int page,
        int size,
        boolean hasNext,
        String continuationToken) {
    public OpenPoolDiscoveryResponse {
        content = List.copyOf(content);
        if (!hasNext && continuationToken != null) {
            throw new IllegalArgumentException("A final discovery page cannot have a continuation token");
        }
        if (hasNext && (continuationToken == null || continuationToken.isBlank())) {
            throw new IllegalArgumentException("A nonfinal discovery page requires a continuation token");
        }
    }
}
