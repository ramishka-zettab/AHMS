package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.pharmacy.TransferService;
import com.zettab.ahms.pharmacy.TransferStatus;
import com.zettab.ahms.pharmacy.TransferView;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.StoreAccess;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Head Office store's stock (AHMS-142): the shared stock view of location S1, with the carton of each item, and
 * its dashboard (AHMS-150).
 */
@Service
public class Store1StockService {

    static final String STORE = "S1";
    private static final String VIEW_KEY = "store1.view";
    /** Needed to see the requests; the transfer list itself narrows them to the stores in scope. */
    private static final String TRANSFER_KEY = "transfer.receive";
    /** How many requests the dashboard shows; the requests screen has them all. */
    private static final PageQuery FIRST_FEW = PageQuery.of(0, 5);

    private final StockViewService stock;
    private final TransferService transfers;
    private final JdbcTemplate jdbc;

    Store1StockService(StockViewService stock, TransferService transfers, JdbcTemplate jdbc) {
        this.stock = stock;
        this.transfers = transfers;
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

    /** What the keeper has to act on: counts, every low or expiring row, and the latest requests. No cost. */
    @Transactional(readOnly = true)
    public Store1DashboardView dashboard(AhmsPrincipal principal) {
        requireRead(principal);
        StockAlertsView alerts = stock.alerts(STORE);
        // Expired batches first: they are the more urgent, and both kinds come earliest expiry first.
        List<AlertLotView> batches = new ArrayList<>(all(page -> stock.alertLots(STORE, AlertStatus.EXPIRED, page)));
        batches.addAll(all(page -> stock.alertLots(STORE, AlertStatus.EXPIRING, page)));
        PageResult<TransferView> requests = DataScope.of(principal).holds(TRANSFER_KEY)
            ? transfers.list(TransferStatus.REQUESTED, STORE, FIRST_FEW, principal) : null;
        return new Store1DashboardView(stock.items(STORE, null, false, FIRST_FEW).totalItems(), alerts.lowStock(),
            alerts.expired() + alerts.expiring(), alerts.warningDays(),
            requests == null ? null : requests.totalItems(),
            all(page -> stock.items(STORE, null, true, page)), batches,
            requests == null ? List.of() : requests.items());
    }

    /** Every row of a paged list, so a dashboard list holds all that its figure counts. */
    private static <T> List<T> all(Function<PageQuery, PageResult<T>> read) {
        List<T> rows = new ArrayList<>();
        PageResult<T> found;
        int page = 0;
        do {
            found = read.apply(PageQuery.of(page++, PageQuery.MAX_SIZE));
            rows.addAll(found.items());
        } while (rows.size() < found.totalItems() && !found.items().isEmpty());
        return rows;
    }

    private static void requireRead(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore(STORE, StoreAccess.READ, VIEW_KEY);
    }
}
