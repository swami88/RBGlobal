package com.rbglobal.interview.backendinterview;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface DockRepository extends JpaRepository<Dock, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select dock from Dock dock where dock.id = :dockId")
    Optional<Dock> findByIdForUpdate(@Param("dockId") long dockId);
}
