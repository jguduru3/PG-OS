package in.truerenewables.pgcontrol.staff;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StaffRepository extends JpaRepository<Staff, Long> {
    Optional<Staff> findByMobile(String mobile);
    Optional<Staff> findByInviteTokenHash(String hash);
    Optional<Staff> findByIdAndOrgId(Long id, Long orgId);
    List<Staff> findByOrgIdOrderByName(Long orgId);
    boolean existsByMobile(String mobile);
}
