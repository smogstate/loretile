# Contributing to Loretile

Thank you for helping. Bug reports, ideas and code are all welcome.

## Reporting a problem

Open an [issue](https://github.com/smogstate/loretile/issues) and include:

- the version (shown in the app and on the release page);
- the steps that lead to the problem;
- what you expected and what happened;
- a screenshot when it helps.

## Contributing code

1. **Sign the Contributor License Agreement.** Your first pull request will
   ask you to sign the [CLA](CLA.md) by posting a comment. You keep the
   copyright of your work; the agreement lets the project offer it under
   the AGPL and under commercial licences ([LICENSING.md](LICENSING.md)).
   Without it a pull request can't be merged.
2. **Keep a pull request to one change**, with a short description of what
   it does and why.
3. **Run the checks** before you send it: `make test` for the language and
   core tests, and the browser checks for the area you changed (see
   `wiki/Code.md` § Tests, or `make checks` for all of them).
4. **Third-party code**: say where it comes from and under which licence. It
   must be compatible with both the AGPL and closed-source use (MIT, BSD,
   Apache-2.0, ISC, EPL and MPL are fine; GPL or AGPL code from elsewhere is
   not).

## Code of conduct

Be kind and assume good intent. Disagreement about code is fine; contempt for
people is not.
