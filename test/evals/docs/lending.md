# Consumer lending: how a loan application is handled

The bank lends money to private customers. An advisor takes a customer's loan application, the bank checks the applicant, scores the risk, and a credit officer decides. An approved loan gets a loan account and is paid out.

## The process

1. **Receive the application.** An advisor enters the loan application together with the customer. The applicant submits it.
2. **Check the applicant.** Two checks run at the same time: a credit check with the credit bureau and a fraud check against the bank's fraud rules.
3. **Score the application.** When both checks are back, the application is scored. The score grades the risk from the amount asked for, the income and the existing debt.
4. **Decide.** A credit officer, never the advisor who entered the application, makes the decision: approve, reject, or ask for documents. When documents are asked for, the advisor collects them and the application is scored again.
5. **Open the account.** For an approved application, core banking opens a loan account.
6. **Pay out.** The disbursement pays the loan out of the loan account into the applicant's payout account, the IBAN the applicant gave.
7. **Notify.** The applicant is told the decision by mail.

## What the process works with

**Loan application.** A customer's request for a loan. Identified by an application number. Must have the amount asked for, the term in months, the net monthly income, the monthly payments on existing debt and the customer segment.

**Applicant.** The person who asks for the loan. Must have a full name, a date of birth and an IBAN: the applicant's own payout account, at any bank, that the loan is paid into. It is not the loan account.

**Credit check.** The credit bureau's answer about the applicant. Must have a result. May have the bureau's reference.

**Fraud check.** The result of screening the application against the fraud rules. Must have a result. May have a reference.

**Score.** The risk grade of an application. Must have a risk grade.

**Decision.** The credit officer's decision on an application. Must have an outcome. May have a note saying why, in one sentence.

**Account.** The loan account that core banking opens for an approved application, separately from the applicant's payout account. Identified by an account number. Must have the principal, the term in months and the loan product. May have the time it was opened.

**Disbursement.** The payment of the loan from its loan account to the applicant's IBAN. Must have the amount paid and the date it was paid.

## How these things are linked

- An applicant submits a loan application. A loan application is submitted by an applicant.
- A credit check is made for a loan application.
- A fraud check is made for a loan application.
- A score rates a loan application.
- A decision decides a loan application.
- A decision is based on a score.
- An account is opened for a loan application.
- An account is held by an applicant.
- A disbursement pays out an account.
- A disbursement is paid to an applicant, into the applicant's IBAN.

## Allowed values

- Customer segment: retail, affluent, private banking.
- Check result (for both checks): clear, needs review.
- Risk grade: low, medium, high.
- Outcome: approve, reject, ask for documents.
- Loan product: consumer loan.

## Rules

- Amounts are in euros and never negative. The amount asked for is between 1 000 and 1 000 000.
- The term is between 6 and 360 months.
- The applicant's name, date of birth and IBAN are personal data and are kept for ten years.
