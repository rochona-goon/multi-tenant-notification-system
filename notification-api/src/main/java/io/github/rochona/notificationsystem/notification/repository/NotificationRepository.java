package io.github.rochona.notificationsystem.notification.repository;

import io.github.rochona.notificationsystem.notification.enums.NotificationStatus;
import io.github.rochona.notificationsystem.notification.model.Notification;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface NotificationRepository extends
        JpaRepository<Notification, Long>, JpaSpecificationExecutor<Notification> {

//    Page<Notification> findAllByTenant(Tenant tenant, Pageable pageable);

    Optional<Notification> findByIdAndTenant(Long id, Tenant tenant);

//    boolean deleteByIdAndTenantAndStatus(Long id, Tenant tenant, NotificationStatus status);

    @Modifying
    @Query("""
    DELETE FROM Notification n
    WHERE n.id = :id
      AND n.tenant = :tenant
      AND n.status = :status
    """)
    int deleteByIdAndTenantAndStatus(@Param("id") Long id, @Param("tenant") Tenant tenant, @Param("status") NotificationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT n
    FROM Notification n
    WHERE n.id = :id
      AND n.tenant = :tenant
    """)
    Optional<Notification> findByIdAndTenantWithLock(
            @Param("id") Long id,
            @Param("tenant") Tenant tenant
    );


}
