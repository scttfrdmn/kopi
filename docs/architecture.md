# Architecture

How kopi implements the burst-core protocol, from the source. The full
cross-language contract is at
[burst-core.dev/burst-core/architecture](https://burst-core.dev/burst-core/architecture/);
the [last section](#differences-from-the-burst-core-contract) lists where kopi
differs from it.

## One jar, two roles

The application jar is both client and worker. `main` registers functions,
then checks `Kopi.isWorker()`:

- Locally, `BURST_WORKER` is unset, so `main` continues and calls `Kopi.map`.
- In a Fargate task, the task definition sets `BURST_WORKER=1`, so `main` calls
  `Kopi.runWorker()` and exits with its return code.

Functions are looked up by name in a process-wide registry, which is why
registration has to happen before the check.

## Session lifecycle

`Kopi.map` and `Kopi.mapTolerant` (and the Scala `Kopi.map`) run the same steps
in `Session`:

1. **Load config** from `BURST_CONFIG_PATH` or `~/.burst/config.json`.
2. **Resolve options.** Each `MapOptions` field falls back to the config file
   when unset ([table](api-java.md#setters)).
3. **Cost preflight.** Estimate USD per hour as
   `workers × (cpu × 0.04048 + memoryGb × 0.004445)`; if a limit is set and the
   estimate is over it, throw before touching AWS.
4. **Session ID.** `jv-{yyyymmdd}-{8 hex}`, with the date in UTC.
5. **Chunk.** Split the items into `min(workers, items.size())` chunks of
   `items.size() / n` items each; the last chunk takes the remainder.
6. **Upload tasks.** Write one `.task` file per chunk, up to 20 uploads at a time.
7. **Write the manifest** (`manifest.json`).
8. **Launch workers.** Register one ECS task definition for the session, then
   call `RunTask` once per chunk.
9. **Poll.** Every 2 seconds, read every task's `.status` file until all of
   them are terminal (`done`, `partial` or `failed`) or the timeout passes.
10. **Download results**, up to 20 at a time, and flatten them in chunk order.
11. **Clean up.** Delete each task's `.task`, `.result` and `.status` files.
    This runs asynchronously and kopi does not wait for it.
12. **Return** the ordered results (`map`) or one `PartialResult` per item
    (`mapTolerant`).

## S3 keys

All keys are in the bucket named by `s3_bucket` in the config.

| Key | Written by | Content |
|---|---|---|
| `sessions/{session-id}/manifest.json` | client | Session manifest (JSON) |
| `sessions/{session-id}/tasks/task-NNNN.task` | client | Task payload (JSON) |
| `sessions/{session-id}/tasks/task-NNNN.result` | worker | Result payload (JSON) |
| `sessions/{session-id}/tasks/task-NNNN.status` | worker | `running`, then `done`, `partial` or `failed` |

Task IDs are `task-` plus the chunk index padded to four digits: `task-0000`,
`task-0001`, and so on. kopi does not write `pending` statuses or `.error` files.
The manifest is not deleted during cleanup.

## Serialization

Items and results are JSON, converted with a default Jackson `ObjectMapper`
on both sides. The client turns each item into a JSON tree; the worker converts
it to the registered `inputType`, calls the function, and converts the result
back to JSON; the client converts that to `resultType`.

Task payload (`.task`):

```text
{"items": [...], "function": "process", "chunk_index": 0}
```

Result payload (`.result`), one entry per item in the chunk:

```text
{"results": [value_or_null, ...], "errors": [null_or_message, ...]}
```

An item is a failure when its `errors` entry is a non-blank string.

## Manifest

Written once, before launch, with these fields:

| Field | Value |
|---|---|
| `session_id` | The session ID |
| `language` | `"java"` (also for Scala calls) |
| `status` | `"running"` |
| `tasks_total`, `chunk_count`, `task_count`, `workers_actual` | Number of chunks |
| `tasks_complete`, `tasks_failed`, `workers_active` | `0` |
| `cost_actual` | `0.0` |
| `cost_estimate_per_hour` | The preflight estimate |
| `created_at` | ISO-8601 UTC timestamp |
| `workers_requested` | The resolved `workers` value |
| `cpu`, `memory_gb`, `backend`, `spot`, `region` | Resolved options |
| `env_hash` | `""` |
| `library_version` | `"0.1.0"` (a constant in `Session.java`) |

kopi does not update the manifest after writing it, so `status` stays
`"running"` and the counters stay at zero.

## ECS launch

One task definition per session:

| Setting | Value |
|---|---|
| Family | `burst-{session-id}` |
| Network mode | `awsvpc` |
| Compatibility | `FARGATE` |
| CPU / memory | `cpu × 1024` units / `memoryGb × 1024` MiB |
| Runtime platform | `LINUX`, `ARM64` when `arch` is `"arm64"`, otherwise `X86_64` |
| Execution role / task role | `execution_role_arn` / `task_role_arn` from the config |
| Container | name `worker`, image `{ecr_base_uri}/kopi-workers:latest`, essential |
| Environment | `BURST_SESSION_ID`, `BURST_S3_BUCKET`, `BURST_REGION`, `BURST_WORKER=1` |
| Logs | `awslogs`, group `/burst/workers`, stream prefix `burst`, group created if missing |

kopi does not deregister the task definition afterwards.

Each `RunTask` call launches one task on the `ecs_cluster` from the config and
overrides the container environment with `BURST_TASK_ID` and
`BURST_FUNCTION_NAME`. With Spot it uses the `FARGATE_SPOT` capacity provider
(weight 1); otherwise launch type `FARGATE`. Calls are issued in batches of
`fargate_quota_vcpu / cpu` tasks, one after another without waiting between
batches.

Networking: all subnets of the region's default VPC, the first security group
named `default` returned for the region, and a public IP on each task.

## Worker mode

`Kopi.runWorker()`:

1. Reads `BURST_SESSION_ID`, `BURST_TASK_ID`, `BURST_S3_BUCKET`, `BURST_REGION`
   and `BURST_FUNCTION_NAME`. If any is missing it returns `1` without writing
   a status.
2. Writes `running` to the task's `.status`.
3. Downloads and parses the `.task` file.
4. Calls the function named in the payload's `function` field on each item. An
   exception fails that item; its message goes into `errors`.
5. Uploads the `.result` file.
6. Writes `partial` if any item failed, otherwise `done`, and returns `0`.

If downloading, parsing, serializing or uploading fails, it writes `failed` and
returns `1`. A `failed` task has no `.result` file, so the client's download
step fails and `map` / `mapTolerant` throw `KopiException`.

`AWS_ENDPOINT_URL`, when set, points the S3, ECS and EC2 clients at another
endpoint (CI uses this with the substrate emulator).

## Worker image

kopi launches `{ecr_base_uri}/kopi-workers:latest` for every session. It does
not build, tag or push the image, and does not create the `kopi-workers` ECR
repository. The image has to:

- contain your application with all its dependencies, including kopi;
- start your `main` by default, since the task definition sets no command or
  entry point;
- match the `arch` option (`amd64` by default, `arm64` for Graviton).

Because the tag is always `latest`, a session runs whatever image was pushed
last.

## Configuration

kopi reads `BURST_CONFIG_PATH` if set, otherwise `~/.burst/config.json`, and
parses it with a default Jackson `ObjectMapper`.

| Key | Default if absent | Used for |
|---|---|---|
| `region` | `us-west-2` | AWS region unless `region(...)` is set |
| `s3_bucket` | `""` | Bucket for all session files |
| `ecs_cluster` | `burst-cluster` | Cluster for `RunTask` |
| `ecr_base_uri` | `""` | Prefix of the worker image URI |
| `execution_role_arn` | `""` | Task definition execution role |
| `task_role_arn` | `""` | Task definition task role |
| `default_workers` | `10` | `workers` fallback |
| `default_cpu` | `2` | `cpu` fallback |
| `default_memory_gb` | `4` | `memoryGb` fallback |
| `backend` | `fargate` | `backend` fallback (manifest only) |
| `spot` | `false` | Spot on when this or `spot(true)` is set |
| `max_cost_per_job` | `0.0` | `maxCost` fallback, compared with the per-hour estimate |
| `cost_alert_threshold` | `0.0` | Read, not used |
| `fargate_quota_vcpu` | `4000.0` | Size of each `RunTask` batch |

A key not in this table makes parsing fail (Jackson rejects unknown
properties by default), and `map` throws
`failed to load burst config: Unrecognized field ...`.

## Differences from the burst-core contract

| Contract | kopi 0.2.0 |
|---|---|
| Status values `pending`, `running`, `done`, `failed` | Writes `running`, `done`, `partial`, `failed`; never `pending` |
| `{task-id}.error` file for failed tasks | Not written; item errors are in the `.result` `errors` array |
| Image `burst-workers-{lang}:{env-hash}`, built from an environment snapshot | `kopi-workers:latest`, not built by kopi; `env_hash` is `""` |
| Session ID `{lang-2char}-...` per language | Always `jv-`, including from Scala (`SessionId.generateScala()` exists but is unused) |
| Manifest set to `"complete"` with the final cost after collection | Written once with `status: "running"`; never updated |
| Quota waves: launch up to quota, wait for completion, launch the next wave | Computes a batch size from `fargate_quota_vcpu`, but launches all batches back to back |
| Task definition deregistered after collection | Not deregistered |
| Five structured error types | `KopiException` and `PartialException`; see the [mapping](api-java.md#error-types-compared-with-burst-core) |
| Detached sessions | Not implemented; `map` always blocks until done |
