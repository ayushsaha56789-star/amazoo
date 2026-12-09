package app.shop.backoffice;

import app.shop.backoffice.Forms.PriceText;
import app.shop.backoffice.Forms.StockList;
import app.shop.backoffice.Forms.StockRow;
import app.shop.backoffice.Forms.StockText;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Stock and prices of single sizes. They have their own addresses, because each may be the work of other people. */
@RestController
@RequestMapping("/api/admin")
class StockController {

    private final StockDesk desk;

    StockController(StockDesk desk) {
        this.desk = desk;
    }

    /** "q" looks in names, web addresses and SKUs. "few" keeps the sizes that are running low or gone. */
    @GetMapping("/stock")
    StockList list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean few,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(Scope.ALL, q, few, page);
    }

    /** How many are on the shelf now. */
    @PutMapping("/stock/{variant}")
    StockRow stock(@PathVariable long variant, @Valid @RequestBody StockText text) {
        return desk.stock(Scope.ALL, variant, text.left());
    }

    @PutMapping("/prices/{variant}")
    StockRow price(@PathVariable long variant, @Valid @RequestBody PriceText text) {
        return desk.price(Scope.ALL, variant, text.price());
    }
}
