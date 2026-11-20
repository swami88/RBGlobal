package com.rbglobal.interview.backendinterview;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "yard")
public class YardProperties {

    private int dockCount;

    public int getDockCount() {
        return dockCount;
    }

    public void setDockCount(int dockCount) {
        this.dockCount = dockCount;
    }
}
