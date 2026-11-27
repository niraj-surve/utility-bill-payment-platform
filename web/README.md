# Web front end

One Angular 22 workspace with two apps and two shared libraries (see the UI/UX Design document).

| Project | Type | What it is |
| --- | --- | --- |
| `projects/portal` | App | Consumer portal: bills, pay, payment status, history, disputes. Dev server on port 4200. |
| `projects/console` | App | Back office for operators, supervisors and biller users. Dev server on port 4201. |
| `projects/ui` | Library | Shared design library: buttons, tables, status badge, money pipe. |
| `projects/api-client` | Library | Client generated from `../api/openapi.yaml`. Never edited by hand. |
| `tools/` | Scripts | Scripts that regenerate the API client. |

## Commands

```bash
npm ci                  # install exact dependency versions
npm run start:portal    # http://localhost:4200
npm run start:console   # http://localhost:4201
npm run build:all       # build libraries, then both apps
npm test                # unit tests (Vitest)
```
