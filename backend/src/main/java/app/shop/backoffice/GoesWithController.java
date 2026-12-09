package app.shop.backoffice;

import app.shop.backoffice.Forms.GoesWithList;
import app.shop.backoffice.Forms.Sequence;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Goes well with this: what the shop shows first next to a product, as the team chose it. */
@RestController
@RequestMapping("/api/admin/products/{id}/goes-with")
class GoesWithController {

    private final GoesWithDesk desk;

    GoesWithController(GoesWithDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    GoesWithList goesWith(@PathVariable long id) {
        return desk.of(id);
    }

    /** The ids of all products that go well with this one, in their new order: an empty list takes them all away. */
    @PutMapping
    GoesWithList chooseGoesWith(@PathVariable long id, @Valid @RequestBody Sequence order) {
        return desk.choose(id, order.ids());
    }
}
