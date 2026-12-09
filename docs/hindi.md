# Hindi

The shop speaks English or Hindi. At the foot of every page a shopper presses **हिंदी** or **English**. The browser
keeps the choice for a year, so the next visit starts in it too. The first page already comes in Hindi: nothing shows in
English first.

## What is in Hindi

- Every page of the shop: its buttons, headings, messages, and the problems shown next to the fields of a form.
- What the server says on a page, such as why it cannot take an order or a coupon.
- The title of every page, and its description for search engines.
- The help, returns, terms and privacy pages.
- Days and months, such as "गुरुवार, 10 दिसंबर". Numbers and money stay as they are: ₹1,299, 6-digit PIN codes.

## What stays English

- **Products**: names, descriptions, colours and sizes. The staff write them, so they stay as the staff wrote them.
- **The admin website.**
- **Texts (SMS) and emails.** A text in Hindi letters holds less than half as many letters, so it costs more.
- What shoppers write: reviews, names and addresses.
- Codes and their names: OTP, UPI ID, GSTIN, IFSC.

## The words

- Everyday Hindi, as people use it when they shop online: शॉप, प्रोडक्ट, सामान, कीमत, ऑर्डर, रिटर्न, डिलीट, साइन इन.
  Short sentences, and "आप" for the shopper.
- The privacy page names the buttons as the shop shows them, such as "वापस आने पर बताएँ" and
  "कीमत कम होने पर बताएँ". A test checks that they stay the same.
- **Before the shop opens**, somebody who speaks Hindi every day should read every page in Hindi once, and correct
  what sounds wrong.

## For whoever changes the shop

- A sentence is written in English in the code and marked: `{{ 'Your orders' | t }}` on a page, `words.t('Your orders')`
  in code. Its Hindi is in `frontend/projects/shop/src/app/words/hi.ts`, found by that English.
- A marked sentence without Hindi does not build. So a new sentence gets its Hindi in `hi.ts` in the same change.
- Changing the English of a sentence changes its key: change it in `hi.ts` too.
- The places in braces, such as `{name}`, stay in the Hindi. Their order may change, as Hindi needs it.
- A sentence from the server is shown with `| tx` or `words.tx`. When `hi.ts` has its English, also with other values in
  its places, it is shown in Hindi. Otherwise it stays English. A shopper never sees a key or an empty space.
- In the cart, "Add" and "more for free delivery." go around the amount in bold. Their Hindi only works together:
  "फ़्री डिलीवरी के लिए **₹120** का और सामान डालें।" So never use "Add" anywhere else. A test checks that the two
  halves read as one sentence.
- The fonts for Hindi are in `styles.css`. Windows, Mac, Android and iPhone all have one of them.

## Hindi product names later

When the staff want to write products in Hindi too, this is the way:

1. The admin website gets a second box, in Hindi, for the name, the description and each colour of a product. They may
   stay empty.
2. The server sends the Hindi to a shopper who chose Hindi, and the English when there is no Hindi.
3. Search looks for a word in both, so "जूते" and "shoes" both find shoes.

Nothing changes for products without Hindi.
