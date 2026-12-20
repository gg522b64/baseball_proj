package com.baseball.ticket.outbox;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

@Component
public class FailedConsumerEventInfoContributor implements InfoContributor {

    private final FailedConsumerEventQueryService queryService;

    public FailedConsumerEventInfoContributor(FailedConsumerEventQueryService queryService) {
        this.queryService = queryService;
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("failedConsumerEvents", queryService.metrics());
    }
}
