package com.rbglobal.interview.backendinterview;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "docks")
public class Dock {

    @Id
    private Long id;

    protected Dock() {
    }

    public Dock(Long id) {
        this.id = id;
    }

    public Long getId() {
        return id;
    }
}
