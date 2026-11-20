package com.rbglobal.interview.backendinterview;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DockInitializer implements ApplicationRunner {

    private final DockRepository dockRepository;
    private final YardProperties yardProperties;

    public DockInitializer(DockRepository dockRepository, YardProperties yardProperties) {
        this.dockRepository = dockRepository;
        this.yardProperties = yardProperties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (yardProperties.getDockCount() < 1) {
            throw new IllegalStateException("yard.dock-count must be at least 1");
        }

        for (long dockId = 1; dockId <= yardProperties.getDockCount(); dockId++) {
            if (!dockRepository.existsById(dockId)) {
                dockRepository.save(new Dock(dockId));
            }
        }
    }
}
