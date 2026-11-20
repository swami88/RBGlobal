package com.rbglobal.interview.backendinterview;

public class DockNotFoundException extends RuntimeException {

    public DockNotFoundException(long dockId) {
        super("Dock " + dockId + " does not exist");
    }
}
