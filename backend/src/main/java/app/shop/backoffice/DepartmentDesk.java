package app.shop.backoffice;

import java.util.List;

import app.shop.backoffice.Forms.DepartmentRow;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.CatalogueEditor;
import app.shop.catalogue.Category;
import app.shop.platform.NotFound;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The departments of the shop. Every change answers with the whole list, as the page shows it. */
@Service
class DepartmentDesk {

    private static final String GONE = "This department does not exist any more.";

    private final Catalogue catalogue;
    private final CatalogueEditor editor;
    private final ActivityLog log;

    DepartmentDesk(Catalogue catalogue, CatalogueEditor editor, ActivityLog log) {
        this.catalogue = catalogue;
        this.editor = editor;
        this.log = log;
    }

    List<DepartmentRow> list() {
        return list(Scope.ALL);
    }

    /** A seller sees every department, with how many of its own products are in each. */
    List<DepartmentRow> list(Scope scope) {
        var counts = catalogue.counts(scope.seller());
        return catalogue.categories().stream().map(c -> {
            var count = counts.getOrDefault(c.id(), new Catalogue.Count(0, 0));
            return new DepartmentRow(c.id(), c.slug(), c.name(), count.products(), count.live());
        }).toList();
    }

    @Transactional
    List<DepartmentRow> add(String name) {
        long id = editor.addCategory(name);
        log.write("department", id, "Added the department “" + find(id).name() + "”.");
        return list();
    }

    /** The web address of the department stays the same, so links that people saved keep working. */
    @Transactional
    List<DepartmentRow> rename(long id, String name) {
        var before = find(id);
        editor.renameCategory(id, name);
        var after = find(id);
        if (!before.name().equals(after.name())) {
            log.write("department", id, "Renamed the department “" + before.name() + "” to “" + after.name() + "”.",
                    List.of(new Change("Name", before.name(), after.name())));
        }
        return list();
    }

    /** The ids of all departments, in their new order. */
    @Transactional
    List<DepartmentRow> order(List<Long> ids) {
        var before = catalogue.categories();
        editor.orderCategories(ids);
        if (!before.stream().map(Category::id).toList().equals(ids)) {
            log.write("department", 0, "Changed the order of the departments.",
                    List.of(new Change("Order", names(before), names(catalogue.categories()))));
        }
        return list();
    }

    @Transactional
    List<DepartmentRow> remove(long id) {
        var before = find(id);
        editor.removeCategory(id);
        log.write("department", id, "Removed the department “" + before.name() + "”.");
        return list();
    }

    private Category find(long id) {
        return catalogue.categories().stream().filter(c -> c.id() == id).findFirst().orElseThrow(() -> new NotFound(GONE));
    }

    private static String names(List<Category> departments) {
        return Phrases.brief(String.join(", ", departments.stream().map(Category::name).toList()));
    }
}
