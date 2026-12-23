package com.shopmcp.user.config;

import com.shopmcp.user.service.BootstrapService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class BootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapRunner.class);

    private final BootstrapService bootstrapService;

    public BootstrapRunner(BootstrapService bootstrapService) {
        this.bootstrapService = bootstrapService;
    }

    @Override
    public void run(ApplicationArguments args) {
        bootstrapService.run()
                .doOnSuccess(done -> log.atInfo().setMessage("Startup bootstrap finished").log())
                .doOnError(error -> log.atError().setMessage("Startup bootstrap failed").setCause(error).log())
                .onErrorComplete()
                .subscribe();
    }
}
