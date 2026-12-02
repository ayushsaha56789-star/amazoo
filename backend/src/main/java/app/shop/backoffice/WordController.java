package app.shop.backoffice;

import java.util.List;

import app.shop.backoffice.Forms.DoneText;
import app.shop.backoffice.Forms.MissedSearch;
import app.shop.backoffice.Forms.Understood;
import app.shop.backoffice.Forms.WordText;
import app.shop.backoffice.Forms.WordsPage;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The words the search understands, and the searches that found nothing. */
@RestController
@RequestMapping("/api/admin")
class WordController {

    private final WordDesk desk;

    WordController(WordDesk desk) {
        this.desk = desk;
    }

    @GetMapping("/words")
    WordsPage page() {
        return desk.page();
    }

    @PostMapping("/words")
    WordsPage add(@Valid @RequestBody WordText text) {
        return desk.add(text);
    }

    @PutMapping("/words/{id}")
    WordsPage change(@PathVariable long id, @Valid @RequestBody WordText text) {
        return desk.change(id, text);
    }

    @DeleteMapping("/words/{id}")
    WordsPage remove(@PathVariable long id) {
        return desk.remove(id);
    }

    /** How the search reads these words now, and what a shopper would find. */
    @GetMapping("/words/try")
    Understood understand(@RequestParam(defaultValue = "") String q) {
        return desk.understand(q);
    }

    @GetMapping("/searches")
    List<MissedSearch> missed() {
        return desk.missed();
    }

    /** The owner has dealt with this search: it leaves the list until somebody misses it again. */
    @PostMapping("/searches/done")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void done(@Valid @RequestBody DoneText text) {
        desk.done(text.words());
    }
}
