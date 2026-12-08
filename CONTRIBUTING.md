# Contributing

## Ground rules

1. **Small, focused commits.** One logical change per commit. Unrelated changes
   go in separate commits.
2. **Tests before commit.** Run the tests relevant to what you changed. Never
   write "tests pass" in a commit, pull request or status file unless you ran
   them and read the output.
3. **No placeholders presented as features.** If something is not implemented,
   leave it out and list it as pending in `PROJECT_STATUS.md`.
4. **No secrets.** Check `git diff --staged` before every commit. Credentials
   belong in `android/local.properties`, `.env` or Edge Function secrets, all of
   which are git-ignored or stored outside the repository.
5. **Honest history.** Do not backdate commits, rewrite history to change how
   the timeline looks, or add empty commits.
6. **Docs move with code.** A change to behavior updates the document that
   describes it in the same commit or the next one.

## Commit messages

[Conventional Commits](https://www.conventionalcommits.org/), imperative mood,
subject at most 72 characters. The body explains why, not what.

```
<type>(<optional scope>): <subject>
```

| Type | Use for |
| --- | --- |
| `feat` | New functionality |
| `fix` | Bug fixes |
| `refactor` | Structural change without behavior change |
| `test` | Tests only |
| `docs` | Documentation only |
| `chore` | Tooling, build, dependencies |
| `perf` | Performance improvements |
| `security` | Security hardening |

Scopes follow the code: `auth`, `driver`, `dispatch`, `wallet`, `rewards`,
`maps`, `db`, `android`, `ci`.

## Before you commit

```bash
git status                      # only what you meant to change
git diff --staged               # read it; look for keys and tokens
scripts/db-local.sh test        # if you touched supabase/
scripts/lint-kotlin.sh          # if you touched android/
```

## Database changes

- Add a new file in `supabase/migrations/`; never edit a merged migration.
- Every new table enables RLS and grants only what clients need.
- Every new function sets `search_path = ''` and is added to the privilege
  allowlist test if clients may call it.
- A change to dispatch, wallet or rewards comes with a test that would fail
  without it.

## Android changes

- Composables take state and callbacks; logic lives in ViewModels and use cases.
- User-visible text goes in string resources.
- New dependencies go in `android/gradle/libs.versions.toml` with a version
  that exists and is compatible with the pinned toolchain.

## Pull requests

Describe what changed, why, and how you tested it. CI must be green.
