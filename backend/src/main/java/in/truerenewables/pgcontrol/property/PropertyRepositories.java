package in.truerenewables.pgcontrol.property;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public final class PropertyRepositories {
    private PropertyRepositories() {}

    public interface PropertyRepository extends JpaRepository<Property, Long> {
        List<Property> findByOrgIdAndActiveTrueOrderByName(Long orgId);
        long countByOrgIdAndActiveTrue(Long orgId);
    }

    public interface RoomRepository extends JpaRepository<Room, Long> {
        boolean existsByPropertyIdAndName(Long propertyId, String name);
        Optional<Room> findByPropertyIdAndName(Long propertyId, String name);
    }

    public interface BedRepository extends JpaRepository<Bed, Long> {
        boolean existsByRoomIdAndLabel(Long roomId, String label);
        Optional<Bed> findByRoomIdAndLabel(Long roomId, String label);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select b from Bed b where b.id = :id")
        Optional<Bed> lockById(Long id);
    }
}
