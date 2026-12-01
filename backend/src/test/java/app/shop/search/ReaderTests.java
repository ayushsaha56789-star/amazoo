package app.shop.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.stream.Collectors;

import app.shop.ShopTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Sentences as people say them, read with the real word list and the sample products. */
@ShopTest
class ReaderTests {

    @Autowired
    Shelf shelf;

    @Autowired
    WordList list;

    Reader.Reading read(String sentence) {
        return Reader.read(sentence, shelf.now().vocabulary(), false);
    }

    static String keys(Reader.Reading reading) {
        return reading.wishes().stream().map(Wish::key).collect(Collectors.joining(" + "));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            red kurta under 900                          | colour:red + word:kurta + price:-900
            Gift for my mother under 1000                | occasion:gift + person:mother + price:-1000
            Something for rainy days                     | use:rain
            Steel bottle for the gym                     | material:steel + word:bottle + use:gym
            Toy for a 4 year old                         | word:toy + person:child
            Yellow kurta                                 | colour:yellow + word:kurta
            Bag for college, fast                        | word:bag + use:college + fast:
            cheap lamp                                   | cheap: + word:lamp
            laptop bag                                   | word:backpack
            I want to buy a black watch for my dad       | colour:black + word:watch + person:father
            wooden toys                                  | material:wooden + word:toy
            chai cups                                    | word:chai + word:mug
            bottle 750 ml                                | word:bottle + word:750ml
            bottle 750ml                                 | word:bottle + word:750ml
            """)
    void sentences(String sentence, String keys) {
        assertThat(keys(read(sentence))).isEqualTo(keys);
        assertThat(read(sentence).leftOut()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            lal kurta 900 se kam                         | colour:red + word:kurta + price:-900
            maa ke liye tohfa 1000 tak                   | person:mother + occasion:gift + price:-1000
            barish ke liye chhata                        | use:rain + word:umbrella
            bachche ke liye khilona                      | person:child + word:toy
            mujhe 2k ke andar ghadi chahiye              | word:watch + price:-2000
            papa ke liye kuch accha                      | person:father
            pani ki botal jaldi                          | word:water + word:bottle + fast:
            500 se 1000 ke beech gift                    | occasion:gift + price:500-1000
            """)
    void hindiInLatinLetters(String sentence, String keys) {
        assertThat(keys(read(sentence))).isEqualTo(keys);
        assertThat(read(sentence).leftOut()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            kurta below ₹900                             | -900
            kurta 900                                    | -900
            kurta 900/-                                  | -900
            kurta rs. 900                                | -900
            kurta Rs 1,20,000                            | -120000
            kurta 1.5k                                   | -1500
            kurta 1 lakh                                 | -100000
            kurta 5 hundred                              | -500
            kurta up to 900 rupees                       | -900
            kurta upto 900                               | -900
            kurta within ₹50                             | -50
            kurta not more than 900                      | -900
            kurta max 900                                | -900
            kurta 900 max                                | -900
            kurta between 500 and 1,000                  | 500-1000
            kurta from 500 to 900                        | 500-900
            kurta 500-900                                | 500-900
            kurta ₹500 to ₹900                           | 500-900
            kurta 900 - 500                              | 500-900
            kurta above 500                              | 500-
            kurta 500+                                   | 500-
            kurta more than 500 under 900                | 500-900
            kurta around 1000                            | 800-1200
            """)
    void prices(String sentence, String price) {
        assertThat(keys(read(sentence))).isEqualTo("word:kurta + price:" + price);
        assertThat(read(sentence).leftOut()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            kurta size m                                 | word:kurta + size:M
            kurta XL                                     | word:kurta + size:XL
            xl kurta                                     | word:kurta + size:XL
            medium size kurta                            | word:kurta + size:M
            kurta in size extra large                    | word:kurta + size:XL
            shoes size 8                                 | word:shoe + size:8
            shoes 8                                      | word:shoe + size:8
            uk 8 shoes                                   | word:shoe + size:8
            shoes number 8                               | word:shoe + size:8
            shoes 8 no                                   | word:shoe + size:8
            lamp made in India                           | word:lamp + origin:india
            Indian lamp                                  | origin:india + word:lamp
            lamp made in Germany                         | word:lamp + origin:germany
            lamp made in germany for desk                | word:lamp + use:desk + origin:germany
            """)
    void sizesAndCountries(String sentence, String keys) {
        assertThat(keys(read(sentence))).isEqualTo(keys);
        assertThat(read(sentence).leftOut()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            stel bottle                                  | material:steel + word:bottle    | stel > steel
            umbrela                                      | word:umbrella                   | umbrela > umbrella
            headfones                                    | word:headphone                  | headfones > headphone
            wter bottle for gym                          | word:water + word:bottle + use:gym | wter > water
            back pack for collge                         | word:backpack + use:college     | back pack > backpack, collge > college
            waterbottle                                  | word:water + word:bottle        | waterbottle > water bottle
            kurtaa coton                                 | word:kurta + material:cotton    | kurtaa > kurta, coton > cotton
            """)
    void aWrongSpellingIsRepairedAndSaid(String sentence, String keys, String repairs) {
        var reading = read(sentence);
        assertThat(keys(reading)).isEqualTo(keys);
        assertThat(reading.repairs().stream().map(r -> r.typed() + " > " + r.used()).collect(Collectors.joining(", "))).isEqualTo(repairs);
        assertThat(reading.leftOut()).isEmpty();
    }

    @Test
    void aWordThatIsStillBeingTypedIsCompletedWithoutARemark() {
        assertThat(keys(read("red kur"))).isEqualTo("colour:red + word:kurta");
        assertThat(keys(read("umb"))).isEqualTo("word:umbrella");
        assertThat(read("red kur").repairs()).isEmpty();
    }

    @Test
    void exactMeansAsItIsWritten() {
        var reading = Reader.read("stel bottle", shelf.now().vocabulary(), true);
        assertThat(keys(reading)).isEqualTo("word:bottle");
        assertThat(reading.leftOut()).containsExactly("stel");
    }

    /** "coat" is near to "cost", a word without meaning. It must not vanish without a word. */
    @Test
    void whatTheShopDoesNotHaveIsNeverDroppedInSilence() {
        for (var word : new String[] {"coat", "cooler", "fridge", "sofa", "tv"}) {
            assertThat(keys(read(word))).as(word).isEmpty();
            assertThat(read(word).leftOut()).containsExactly(word);
        }
    }

    @Test
    void whatMeansNothingIsSaid() {
        assertThat(read("kurta xyzzy under 900").leftOut()).containsExactly("xyzzy");
        assertThat(read("xyzzy").hopeless()).isTrue();
        assertThat(read("").hopeless()).isFalse();
        assertThat(read("something for my").hopeless()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Gift for my nani        | Good as a gift; For your nani
            mummy ke liye           | For your mummy
            kurta under 120000      | Kurta; Up to ₹1,20,000 at your door
            shoes size 8            | Shoes; Size 8
            made in india           | Made in India
            toy for 18 month old    | Toy; For a child
            """)
    void chipsSpeakPlainly(String sentence, String labels) {
        assertThat(read(sentence).wishes().stream().map(Wish::label).collect(Collectors.joining("; "))).isEqualTo(labels);
    }

    /** Nothing that somebody types may break the search or keep the server busy. */
    @Test
    void strangeSentencesAreHarmless() {
        for (var sentence : new String[] {"", " ", "₹", "₹₹₹", "-", "under", "under under 900 900", "900 900", "size", "size size",
                "made in", "made in the", "1,2,3", "0", "under 0", "0.0000001k", "99999999999999999999", "999999999 lakh", "%_\\'\";--",
                "<script>alert(1)</script>", "कुर्ता", "红色", "🎁", "a".repeat(120), "1".repeat(120), "ab ".repeat(40), "\u0000",
                "$1 \\1 {word}", "kurta under $1", "size $1 \\", "made in $1"}) {
            var start = System.nanoTime();
            assertThat(read(sentence)).isNotNull();
            assertThat(System.nanoTime() - start).as(sentence).isLessThan(500_000_000L);
        }
    }

    @Test
    void everyWordOfTheListStandsInOneLineOnly() {
        var seen = new HashSet<String>();
        for (var line : list.lines()) {
            for (var word : line.words().stream().map(Words::key).distinct().toList()) {
                assertThat(seen.add(word)).as(word).isTrue();
            }
        }
    }
}
