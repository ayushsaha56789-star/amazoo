/**
 * The texts the shop sends to people's phones, and the emails to the addresses they confirmed. A message waits in the
 * outbox until the SMS service or the email service took it, and is tried again when one is down. Every text is in one
 * list, word for word, as it is registered on the DLT platform. On the laptop nothing leaves: the test inbox shows it.
 */
@org.jspecify.annotations.NullMarked
package app.shop.messages;
