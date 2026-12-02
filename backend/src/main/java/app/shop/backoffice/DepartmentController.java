package app.shop.backoffice;

import java.util.List;

import app.shop.backoffice.Forms.DepartmentRow;
import app.shop.backoffice.Forms.DepartmentText;
import app.shop.backoffice.Forms.Sequence;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The departments of the shop. Every answer is the whole list, in the order of the shop. */
@RestController
@RequestMapping("/api/admin/departments")
class DepartmentController {

    private final DepartmentDesk desk;

    DepartmentController(DepartmentDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    List<DepartmentRow> list() {
        return desk.list();
    }

    @PostMapping
    List<DepartmentRow> add(@Valid @RequestBody DepartmentText text) {
        return desk.add(text.name());
    }

    @PutMapping("/{id}")
    List<DepartmentRow> rename(@PathVariable long id, @Valid @RequestBody DepartmentText text) {
        return desk.rename(id, text.name());
    }

    /** The ids of all departments, in their new order. */
    @PutMapping
    List<DepartmentRow> order(@Valid @RequestBody Sequence order) {
        return desk.order(order.ids());
    }

    /** Only an empty department can go. */
    @DeleteMapping("/{id}")
    List<DepartmentRow> remove(@PathVariable long id) {
        return desk.remove(id);
    }
}
