package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.StoreAccess;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The Head Office store's stock (AHMS-142): the shared stock view of location S1, with the carton of each item. */
@Service
public class Store1StockService {

    private static final String STORE = "S1";
    private static final String VIEW_KEY = "store1.view";

    private final StockViewService stock;
    private final JdbcTemplate jdbc;

    Store1StockService(StockViewService stock, JdbcTemplate jdbc) {
        this.stock = stock;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResult<Store1ItemView> items(String q, PageQuery page, AhmsPrincipal principal) {
        requireRead(principal);
        PageResult<StockItemView> found = stock.items(STORE, q, false, page);
        Map<Long, Store1ItemView> cartons = new HashMap<>();
        List<Long> ids = found.items().stream().map(StockItemView::itemId).toList();
        if (!ids.isEmpty()) {
            String marks = String.join(",", ids.stream().map(id -> "?").toList());
            jdbc.query("SELECT item_id, unit_code, carton_size FROM pharmacy.store1_item WHERE item_id IN (" + marks
                + ")", rs -> {
                    cartons.put(rs.getLong("item_id"),
                        new Store1ItemView(null, rs.getString("unit_code"), rs.getBigDecimal("carton_size")));
                }, ids.toArray());
        }
        List<Store1ItemView> items = found.items().stream().map(item -> {
            Store1ItemView carton = cartons.get(item.itemId());
            return carton == null ? new Store1ItemView(item, null, null)
                : new Store1ItemView(item, carton.unit(), carton.cartonSize());
        }).toList();
        return PageResult.of(items, page, found.totalItems());
    }

    @Transactional(readOnly = true)
    public ItemLotsView lots(long itemId, AhmsPrincipal principal) {
        requireRead(principal);
        return stock.lots(STORE, itemId);
    }

    private static void requireRead(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore(STORE, StoreAccess.READ, VIEW_KEY);
    }
}
