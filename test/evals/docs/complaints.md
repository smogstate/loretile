# Customer complaint handling

An online shop handles the complaints of its customers about their orders. Every complaint is answered within five working days.

## The process, step by step

1. **Receive.** A customer files a complaint by email, by phone or through the web form. The complaint is registered with the time it was received. A new complaint is open.
2. **Assign.** A team lead assigns the complaint to an agent. The complaint is now in progress.
3. **Investigate.** The agent looks up the order the complaint is about and the products in it.
4. **Resolve.** The agent decides a resolution: a replacement, a refund, an explanation, or a rejection.
5. **Refund.** When the resolution is a refund, finance pays the refund to the customer.
6. **Close.** The agent tells the customer the resolution, and the complaint is resolved.

## What the process works with

**Customer.** A person who buys in the shop. Identified by a customer number. Must have a name and an email address.

**Order.** What a customer bought at one time. Identified by an order number. Must have the order date.

**Product.** Something the shop sells. Identified by a SKU. Must have a name.

**Complaint.** A customer's report that something went wrong with an order. Identified by a complaint number. Must have the time it was received, the channel and a status.

**Agent.** An employee who handles complaints. Identified by an agent ID. Must have a name. May have a team.

**Resolution.** What the agent decided about a complaint. Must have a kind and the date it was decided.

**Refund.** Money paid back to a customer. Must have the amount and the date it was paid.

## How these things are linked

- A customer files a complaint. A complaint is filed by a customer.
- A customer places orders. An order is placed by a customer.
- A complaint concerns an order.
- An order contains products.
- An agent handles a complaint.
- A complaint ends with a resolution.
- A resolution can include a refund.
- A refund is paid to a customer.

## Allowed values

- Channel: email, phone, web form.
- Status: open, in progress, resolved.
- Resolution kind: replacement, refund, explanation, rejection.
