# Tax codes of the products: suggestions for the accountant

Every product of the shop has two tax fields on its page in the admin (Products, then the product): its **HSN code** and
its **GST rate**. The invoices print them. This page lists what Claude suggested for the sample products of the test
shop, why, and what the accountant should check before the shop opens. **None of it is checked yet.** The owner's own
products need the same two fields, from the accountant, before they go on sale.

## How the shop uses them

- **Prices include GST.** The shop works out the tax inside each price; the shopper pays the price shown.
- **Until the GSTIN is written** on the Shop details page, every invoice is a bill without tax, and the two fields are
  not printed. Once it is written, the invoices become tax invoices, with CGST and SGST inside the state of the shop and
  IGST outside it. A product without a GST rate cannot go on sale then, and its orders cannot be packed.
- **The invoice is made when the parcel is packed**, with the HSN code and rate the product has at that moment. A later
  change does not touch invoices already made.
- **Delivery** is taxed at the highest rate of the things in the parcel (the owner's choice).
- **A coupon** lowers what the things cost, never the delivery. Each line of the invoice is what was paid for it,
  after its part of the coupon, with the tax inside that amount. See [coupons.md](coupons.md).
- The rates the admin offers are those since **22 September 2025** ("GST 2.0"): 0%, 0.25%, 1.5%, 3%, 5%, 18% and 40%.
- An HSN code has 4, 6 or 8 digits. The suggestions below use 4, which is what a business with a turnover up to ₹5 crore
  prints; above ₹5 crore it is 6. The longer codes are in the last column.

## Credit notes for returns

- **Every return gets a credit note** when its money is sent back (the owner's choice), if its order has an invoice. It
  lowers that invoice by what came back, as section 34 of the CGST Act and rule 53 ask.
- Its number has a series of its own, with no gaps, starting again every financial year: **CN/26-27/000001**. That is
  why the invoice numbers may not start with CN.
- It lists what came back as the invoice listed it: each thing at the price paid, with the HSN code and GST rate it had
  when the order was packed, and the delivery charge when that was given back too, taxed as the invoice taxed it. It
  names the seller as they were on the day it was made.
- The shopper downloads it on their order's page, and the staff on the return's page in the admin.

## The suggestions

| Product | HSN | GST | Why | To check |
| --- | --- | --- | --- | --- |
| Wide umbrella, one-hand open | 6601 | 5% | Umbrellas, cut from 12% | 6601 91 if the shaft folds (telescopic), else 6601 99 |
| Steel bottle, 750 ml | 9617 | 18% | "Double wall, keeps water cold or hot": a vacuum flask | A plain steel bottle without the vacuum is 7323 93 at 5% |
| Reading lamp, warm light | 9405 | 18% | Lamps and light fittings | Most sources say 18% since September 2025, a few say 5%; LED desk lamps are 9405 21 |
| Everyday shoes | 6404 | 5% | Shoes with a textile upper, up to ₹2,500 a pair | Above ₹2,500 a pair it is 18%: the rate must be changed by hand if the price goes over |
| Table plant with clay pot | 0602 | 0% | A living plant; the pot comes with it | Whether plant and pot are one supply (the plant's 0%) or two (the pot 6914 at 5%) |
| Chai mug, 320 ml | 6912 | 5% | Stoneware tableware, cut from 12% | 6912 00 |
| Rainproof backpack, 24 L | 4202 | 18% | Bags with an outer of plastic or cloth | 4202 92 |
| Cotton kurta | 6211 | 5% | Cotton clothes up to ₹2,500 a piece | Men's 6211 32 or women's 6211 42 (some use 6205 or 6206); above ₹2,500 a piece it is 18% |
| Wooden toy train | 9503 | 5% | Toys, cut from 12% | 9503 00 |
| Wireless headphones | 8518 | 18% | Headphones | 8518 30 |
| Iron kadhai, 24 cm | 7323 | 5% | Cast iron kitchenware, cut from 12% | 7323 91 |
| Fitness watch | 8517 | 18% | A wrist device that sends data to a phone | 8517 62; some use 9102 (watches), also 18% |

## Questions for the accountant

1. Are the codes and rates above right for the owner's real products, and how many digits should the invoices print?
2. Shoes and clothes: is the ₹2,500 limit on the price with GST or without it? The shop's prices include GST.
3. The plant with its pot: one supply or two?
4. Anything the shop prints on its invoices that should be different (see a sample invoice in the admin, on a packed
   order).
5. Credit notes: are they right as they are (see one in the admin, on a return whose money was sent)? Before the GSTIN
   is written, the invoices are bills without tax: should a return of such an order get a credit note too, as now, or
   another paper?
6. Section 34 allows a credit note only until 30 November after the end of the financial year, or the yearly return if
   that is filed earlier. Returns here end within 7 days of delivery, so this should never be near; is anything else
   needed in the GST returns (GSTR-1) for them?

When the answers are in, change the two fields on each product's page in the admin. The activity log keeps who changed
what and when.

## Sources

The rates of September 2025, as the press and tax websites reported them (not the notification itself, which the
accountant should read: Notification 9/2025-Central Tax (Rate)):

- [Big GST cuts from Sept 22: what is cheaper now, Business Today](https://www.businesstoday.in/personal-finance/tax/story/big-gst-cuts-from-sept-22-see-whats-cheaper-now-and-what-got-pricier-full-breakdown-inside-492411-2025-09-03)
- [GST rates on ceramics, glassware and handicrafts cut to 5%, NewsOnAir](https://www.newsonair.gov.in/next-gen-gst-reforms-reduce-rates-on-ceramics-glassware-and-handicrafts-to-5)
- [Rate changes of the GST Council, PIB](https://static.pib.gov.in/WriteReadData/specificdocs/documents/2025/sep/doc2025921642801.pdf)
- [GST on footwear, caclubindia](https://www.caclubindia.com/articles/footwear-gst-rate-51094.asp)
- [GST on clothes above ₹2,500, caclubindia](https://www.caclubindia.com/news/gst-rate-on-apparel-rationalised-18-percent-tax-for-garments-above-rs-2500-25945.asp)
- [18% GST on school bags and more, The Wire](https://thewire.in/economy/18-gst-on-pens-school-bags-printed-books-from-sept-22-under-new-cbic-rules)
- [HSN 4202, taxclue](https://taxclue.in/hsn-code/4202)
- [HSN 9405, taxclue](https://taxclue.in/hsn-code/9405) and [Tally](https://tallysolutions.com/gst/hsn-code-9405-product-classification-gst-rate-business-filing-guide/)
- [LED lamps 9405 and 8539, Busy](https://busy.in/hsn/led-bulb-hsn-code/)
- [Vacuum flasks 9617, ClearTax](https://cleartax.in/s/vacuum-flasks-gst-rates-hsn-code-9617)
