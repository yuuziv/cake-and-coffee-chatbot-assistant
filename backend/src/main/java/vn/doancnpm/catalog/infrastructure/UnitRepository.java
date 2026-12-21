package vn.doancnpm.catalog.infrastructure;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.MeasurementUnit;
import java.util.*;

public interface UnitRepository extends JpaRepository<MeasurementUnit,UUID> {

}
