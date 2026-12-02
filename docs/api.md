# API

TESK API implements the [GA4GH TES API
1.1](https://github.com/ga4gh/task-execution-schemas) (see [TES 1.1
fields](#tes-11-fields)) under the base path
`/ga4gh/tes/v1` (setting `openapi.taskExecutionService.base-path`):

Method | Path | Operation
--- | --- | ---
`GET` | `/service-info` | Information about the service
`POST` | `/tasks` | Create a task
`GET` | `/tasks` | List tasks (in pages, optionally only those with a name prefix, a state or tags; see [Listing tasks](#listing-tasks))
`GET` | `/tasks/{id}` | Get a task
`POST` | `/tasks/{id}:cancel` | Cancel a task (answers with an empty object, `{}`)

The API description (OpenAPI 3.1) is at `/v3/api-docs` (JSON) and
`/v3/api-docs.yaml` (YAML). Its former path, `/v2/api-docs` (Swagger 2.0
before 2.0.0, an alias of `/v3/api-docs` in 2.0.0), is gone in 2.1.0 and
later (see [Upgrading](upgrading.md#to-210)).

With the `auth` profile (the default), all endpoints need a valid access
token, except the API description, the Swagger UI (if it is on) and, unless
`TESK_API_SERVICE_INFO_PUBLIC` is `false`, service info, which ignore tokens;
see [Access control](access-control.md).

## Listing tasks

`GET /tasks` lists the tasks that the user may see, in the order in which
Kubernetes lists their taskmaster jobs (by task ID), in the views `MINIMAL`
(the default), `BASIC` and `FULL`.

- `page_size` sets how many tasks TESK API reads from Kubernetes for one
  page, from 1 to 2048 (TES asks for less than 2048). Without it, or if it
  is empty, a page has at most 256 tasks, the default of TES, so a request
  without `page_size` can also return a `next_page_token`: follow it to get
  all tasks. Other values, also those that aren't whole numbers, are
  refused with `400 Bad Request`. `next_page_token` is the continue token
  of Kubernetes; pass it as `page_token` to get the next page.
  It is left out on the last page. Kubernetes accepts it for a limited time
  only (by default about 5 minutes, until etcd compacts its history).
- `name_prefix` lists only the tasks whose names start with it
  (case-sensitive); tasks without a name are left out. An empty `name_prefix`
  filters nothing.
- `state` lists only the tasks in that state. It accepts every `tesState`
  of TES 1.1, in capitals (e.g. `RUNNING`, also `CANCELING` and
  `PREEMPTED`; see [Getting tasks](index.md#getting-tasks) for when TESK
  API reports them);
  other values are refused with `400 Bad Request`, and the message names
  `state`. An empty `state` filters nothing.
- `tag_key` and `tag_value` list only the tasks with these tags. Repeat
  them for more tags (`?tag_key=WORKFLOW_ID&tag_value=cwl-01234&tag_key=LAB`):
  the n-th `tag_value` belongs to the n-th `tag_key`. A task matches if it
  has every key, with the same value (case-sensitive); a key without a
  value, or with an empty one, matches any value of that key, also `""`. A
  task without the key never matches. A repeated key is one more tag that
  must match, so `foo=bar` and `foo=baz` together match no task. Each
  parameter is one key or value, commas included. An empty `tag_key`
  filters nothing (its `tag_value` is ignored; the values of the keys after
  it keep their positions). More `tag_value`s than `tag_key`s, also empty
  ones, are refused with `400 Bad Request`.

All filters combine: a task must match each of them, in every view. The
state filter uses the state that the same response reports: TESK API reads
the task's jobs and pods with several requests to Kubernetes, so a task that
changes its state while they are read can be filtered by a state that
combines both moments, as its reported state does.

Task names, tags and states aren't Kubernetes labels, so Kubernetes can't
select them: TESK API reads the tags from the task stored with the
taskmaster's job and derives the state from all the task's jobs, so it
filters each page after reading it. Pages can therefore be shorter
than `page_size`, even empty, while `next_page_token` is still set (TESK
API also leaves out the jobs of other users that Kubernetes selects with
the same label, see [Task creators](access-control.md#task-creators)). The TES specification
doesn't forbid this: keep requesting pages until `next_page_token` is left
out, not until a page is shorter than `page_size`.

An expired or malformed `page_token` (one that Kubernetes refuses with
`410 Gone`, or with `400 Bad Request` because of the continue token) is
refused with `400 Bad Request`; the message names `page_token`, but not
its value. Start again without `page_token`. Other errors of Kubernetes,
also for forged tokens that it can't tell apart from its own failures, still
give `500 Internal Server Error`.

## TES 1.1 fields

TESK accepts the fields that TES 1.1 added to tasks:

- `outputs[].path_prefix`: an output whose `path` has wildcards (`*`, `?`,
  `[`) and a `path_prefix` uploads each match to `url`, a directory, plus
  its path below `path_prefix` (e.g. `/data/s1/out.bam` for the `path`
  `/data/*/out.bam` and `path_prefix` `/data` to `url`/`s1/out.bam`). A
  pattern that matches nothing uploads nothing and doesn't fail the task.
  `path_prefix` must be an absolute path, and the part of `path` before
  its first wildcard or a directory above it (`/data` or `/` for
  `/data/*/out.bam`, not `/data/s1`); `path` must have no wildcards in its
  first component (`/*.bam` is refused), as the output is mounted at that
  part. Both are refused with `400 Bad Request`. TES 1.1 requires
  `path_prefix` for a `path` with wildcards: without it, outputs to other
  URLs than `file:` ones are refused with `400 Bad Request` (they would
  take the pattern as a file name and fail after the executors ran).
  Outputs to `file:` URLs, and to URLs without a scheme, which the filer
  takes as `file:`, keep TES 1.0's behaviour without `path_prefix`: the
  matches are copied into the URL's directory. This needs a taskmaster and
  filer that support it (see
  [tesk-core#134](https://github.com/elixir-cloud-aai/tesk-core/pull/134)).
- `inputs[].type` and `outputs[].type`: optional, as in TES 1.1. Left out
  or `null`, the type is `FILE`; directories still need `type: DIRECTORY`,
  as TESK doesn't infer it. Other values are refused with
  `400 Bad Request`.
- `inputs[].streamable`: accepted and ignored, as TES allows: inputs are
  always downloaded before the executors start.
- `executors[].ignore_error`: with `true`, a failure of the executor
  doesn't end the task.
    - The executor's job gets the annotation `ignore-error: "true"`, and
      the taskmaster goes on with the next executor and the outputs filer,
      as if the executor had completed. The task ends `COMPLETE` if the
      other jobs complete, including the outputs filer if the task has
      outputs: a taskmaster that stopped at the failure without uploading
      them gives `SYSTEM_ERROR`. The executor log keeps the executor's
      `exit_code` (and, with `FULL`, `stdout`), so clients see the failure
      there.
    - Failures that the executor's pods report are ignored: a non-zero exit
      code, but also an eviction, preemption or OOM kill.
    - Failures of jobs that the taskmaster ended itself aren't, as the
      executor may never have run. A pod that couldn't start (e.g. an image
      that can't be pulled) fails its job with the reason
      `DeadlineExceeded`, which gives `EXECUTOR_ERROR`. An executor whose
      pod wasn't scheduled in time usually has its job deleted, and the
      missing executor gives `SYSTEM_ERROR`.
    - It needs a taskmaster that supports the annotation
      ([tesk-core#142](https://github.com/elixir-cloud-aai/tesk-core/issues/142));
      see [Upgrading](upgrading.md) for what older ones do.
- `resources.backend_parameters`: TESK supports none (service info lists
  none, see [Service info](#service-info)).
    - With `backend_parameters_strict` set to `true`, for which TES asks to
      refuse the task, such tasks are refused with `400 Bad Request`.
    - Otherwise TESK ignores them, as TES asks: they are neither stored nor
      returned.
    - TESK logs a warning that names their keys (not their values), and
      returns it in `logs[0].system_logs` with the view `FULL`, after the
      taskmaster's log, e.g. `Ignored backend_parameters, which TESK
      doesn't support: ["VmSize"]`. The keys are kept for this in the
      annotation `ignored-backend-parameters` of the taskmaster's job.
    - Tasks created by earlier versions, which stored them, don't return
      them either, but have no warning.

Service info reports the TES version 1.1.0 (`type.version`).

## Differences from TES 1.1

TESK API implements TES 1.1 with these differences, which clients should
know about:

- `executors[].ignore_error: true` ignores only the failures that the
  executor's pods report, not those of executors that the taskmaster ended
  because their pod couldn't start or be scheduled (see [TES 1.1
  fields](#tes-11-fields)).
- `resources.preemptible` and `resources.zones` are accepted and returned,
  but have no effect on where the task runs, as TES allows.
- `inputs[].streamable` is accepted and ignored (see [TES 1.1
  fields](#tes-11-fields)).
- `page_size` may also be 2048, while TES asks for less (see [Listing
  tasks](#listing-tasks)).
- In executor logs, `exit_code` is left out until the executor's container
  has terminated, and `stdout` holds both output streams of the executor,
  while `stderr` is left out (see [Executor logs](#executor-logs)).
- `logs[].outputs` is empty with a taskmaster and filer older than
  [tesk-core#144](https://github.com/elixir-cloud-aai/tesk-core/issues/144),
  and may lack files of tasks with very
  many outputs or of TES 1.0 wildcard outputs (see [Output file
  logs](#output-file-logs)).
- TESK API sends no CORS headers by default. To use it from web pages of
  other origins, as TES asks of such implementations, list them in
  `TESK_API_CORS_ALLOWED_ORIGINS` (see [Cross-origin
  requests](configuration.md#cross-origin-requests-cors)); TESK API allows
  only these origins, never all.

## Resources

`resources.cpu_cores` of a task sets both the CPU request and the CPU limit of
each executor's container. The TES specification defines it as an integer;
TESK API also accepts decimal numbers with up to 3 decimals (Kubernetes counts
CPU in thousandths of a core), e.g. `0.5` for half a core (requested from
Kubernetes as `500m`), up to `999999.999`; trailing zeros don't count
(`0.5000` is `0.5`). Numbers with more digits or decimals are refused with
`400 Bad Request`. TESK API returns the number as it was given; whole numbers
stay integers, also if given with an exponent (`1e3` is returned as `1000`).

`cpu_cores`, `ram_gb` and `disk_gb` must be positive if they are given: `0`
and negative numbers are refused with `400 Bad Request`. `ram_gb` must be at
least `0.000001`, the smallest amount that TESK API requests (it rounds RAM
to 6 decimals before it asks Kubernetes). Leave a field out instead: TESK API
then gives the executors the deployment's default CPU
(`TESK_API_TASKMASTER_EXECUTOR_DEFAULT_CPU`, 1 by default, as both the
request and the limit; see [Pod security and
resources](configuration.md#pod-security-and-resources)), requests no RAM
(the defaults of the namespace's LimitRange may apply), and 0.1 GB for the
task's volume. `cpu_cores` and `ram_gb` are both the request and the limit
of every executor.

## Private executor images

> **Experimental workaround for proof-of-concept use only.** The
> `docker_registry`, `docker_login` and `docker_pass` executor fields are
> TESK-specific extensions, not part of the GA4GH TES specification. Clients
> should not rely on them in production. TESK will deprecate this workaround
> as soon as GA4GH provides guidance for passing secrets, and remove it once
> a common replacement is implemented across TES implementations. See the
> [TES discussion](https://github.com/ga4gh/task-execution-schemas/issues/167).

To pull a private executor image, include `docker_registry`, `docker_login`
and `docker_pass` on that executor in `POST /tasks`:

```json
{
  "executors": [{
    "image": "registry.example.org/project/tool:1.0",
    "command": ["tool"],
    "docker_registry": "registry.example.org",
    "docker_login": "robot",
    "docker_pass": "registry-access-token"
  }]
}
```

All three fields are required together. `docker_registry` is the registry
address used as the key in Docker's `auths` configuration; it must match the
registry serving the image. For Docker Hub, use
`https://index.docker.io/v1/`, as in [Kubernetes' private registry
example](https://kubernetes.io/docs/tasks/configure-pod-container/pull-image-private-registry/).
Do not put a username or password in this address: `docker_registry` is
stored with the task and returned by the API. Addresses containing whitespace
or `@` are rejected. TESK API creates a Kubernetes Secret of type
`kubernetes.io/dockerconfigjson` for that executor and sets its Job pod's
`imagePullSecrets`. Each executor may use different credentials; public-image
executors need none. The Secret is owned by the taskmaster Job, so Kubernetes
removes it when that Job is removed. Without a task TTL, the job and Secret
remain until an operator deletes the job; see [Deleting tasks](index.md#deleting-tasks).

The API validates the request and creates the Secret, but Kubernetes pulls the
image later. An incorrect registry key or expired token can still cause the
executor pod to fail with `ImagePullBackOff`; inspect its pod events to diagnose
the pull failure. Send credentials to TESK API over HTTPS and use a scoped
registry token. Kubernetes Secret data is base64-encoded, not encrypted by
base64; restrict who can read Secrets in the namespace and configure
[encryption at rest](https://kubernetes.io/docs/tasks/administer-cluster/encrypt-data/)
where needed.

`docker_login` and `docker_pass` are create-only fields. TESK API does not put
them in the taskmaster Job's task annotation or its ConfigMap, and does not
return them in `GET /tasks` or `GET /tasks/{id}`.

## Executor logs

With the views `BASIC` and `FULL`, a task's `logs[0].logs` has one entry per
executor whose Kubernetes job exists, in the order of the executors. An
executor whose job hasn't been created yet, or never will be because the task
ended or was cancelled before, has no entry; an executor whose job exists but
whose pod is still pending has one.

- `start_time` and `end_time` are the start and completion times of the
  executor's Kubernetes job. Each is left out until Kubernetes has recorded
  it, and `start_time` can be earlier than the moment the executor's
  container started, e.g. while its pod waits for a node or an image.
- `stdout` is `""` with `BASIC`. With `FULL`, it is the log of the executor's
  pod: what the container wrote to its standard output and standard error,
  as Kubernetes keeps it. Streams that the executor redirects to files
  (`stdout` and `stderr` of the TES executor) aren't in it.

`exit_code` is left out until the executor's container has terminated, e.g.
while the executor is queued or running, or if its pod was removed before it
ended (as on cancellation). This deviates from the TES specification, which
requires `exit_code` in every executor log: clients must accept executor logs
without it.

## Output file logs

With the views `BASIC` and `FULL`, a task's `logs[0].outputs` lists the
files that the outputs filer uploaded, one entry per file (directory
outputs and wildcard matches flattened into their files), each with its
`url`, its `path` in the executors and its `size_bytes`, as TES 1.1
specifies. For tasks without outputs, and until the taskmaster has stored
the files after the outputs filer completed (the task is `RUNNING` until
then), it's an empty array (`[]`).

The taskmaster stores the files as the annotation `output-file-logs` of
the outputs filer's job, from which TESK API reads them; this needs a
taskmaster and filer of a tesk-core release with
[tesk-core#144](https://github.com/elixir-cloud-aai/tesk-core/issues/144)
(see the taskmaster's and the filer's docs there). Other keys of a stored
file are ignored; an annotation that isn't a list of files with the text
fields `url`, `path` and `size_bytes` (a string of digits, as in TES)
gives an empty array, also if only one entry isn't such a file. With older
images, or if the
taskmaster couldn't read or store the files (it logs a warning and the task
completes anyway), the array stays empty, and clients that need the
uploaded files must look them up at the outputs' `url`s. The list holds at
most about 200,000 bytes of JSON: for tasks with very many files, the last
ones are left out. Wildcard outputs without `path_prefix` (TES 1.0, only
for `file:` URLs and URLs without a scheme) give no entries. The `url`s
are those of the task's outputs, so they carry what those carry (e.g. the
signature of a presigned URL), as `outputs[].url` in the same answer does.

With the annotation, each outputs filer's job of a finished task with
outputs can be up to about 200 KB larger. `GET /tasks` therefore reads only
the filers' jobs of the page's tasks, by their label `taskmaster-name`,
which taskmasters of tesk-core 0.12.0 and later
([tesk-core#147](https://github.com/elixir-cloud-aai/tesk-core/issues/147))
put on them, in requests of up to 100 tasks each
([#177](https://github.com/elixir-cloud-aai/tesk-api/issues/177)). Older
taskmasters don't label the filers' jobs: while a task of the page has
inputs, outputs or volumes but no labelled filer job (e.g. one started by
such a taskmaster, or one whose first filer hasn't started yet, such as a
queued task or a task without inputs whose executors run), `GET /tasks`
also reads all filers' jobs without the label in the namespace, in one
more request. Tasks without inputs, outputs and volumes, which never have
filers, don't need it. These unlabelled jobs are those of taskmasters
before tesk-core 0.12.0, which don't store output file logs either, so they
stay small;
once the tasks of older taskmasters are deleted (e.g. with the
taskmaster's TTL, see [Deleting tasks](index.md#deleting-tasks)), that
request returns nothing.

## Swagger UI

The Swagger UI lists the endpoints and lets you try them, also with a token
from its built-in OpenID Connect client (see [Access
control](access-control.md#built-in-client)). It is off by default; set
`TESK_API_SWAGGER_UI_ENABLED` to `true` to serve it, with its static
resources and its configuration (`/v3/api-docs/swagger-config`), at
`/swagger-ui/index.html`, to which the root path (`/`) then redirects (see
[Configuration](configuration.md)). While it is off, these paths answer `404
Not Found`.

## Service info

`GET /service-info` describes the service, following the [GA4GH Service
Info](https://github.com/ga4gh-discovery/ga4gh-service-info) schema: its ID,
name, type (`org.ga4gh:tes`, version `1.1.0`: TESK API implements TES
1.1.0), organisation, contact and documentation URLs, version, the storage
locations it supports and, in `tesResources_backend_parameters`, the keys of
`resources.backend_parameters` that it supports: none (`[]`, see [TES 1.1
fields](#tes-11-fields)). The content comes from a YAML file, set by
`TESK_API_SERVICE_INFO_LOCATION` (by default the built-in
[`service-info.yaml`](https://github.com/elixir-cloud-aai/tesk-api/blob/dev/src/main/resources/service-info.yaml)).
Set it to a file of your deployment, e.g. from a ConfigMap: the built-in one
describes a test environment. Service info always reports
`tesResources_backend_parameters: []`: TESK supports no backend parameters,
whatever the file lists (it logs a warning if the file lists any). If the
file sets no `version`, service info reports the version of the running TESK
API (from the build info in its jar), so it stays right after an upgrade of
only the image; a `version` in the file wins.

By default, service info is public, also with the `auth` profile, so that
registries and clients can see what a service offers and how to get access.
To require a token for it, set `TESK_API_SERVICE_INFO_PUBLIC` to `false` (see
[Configuration](configuration.md#service-info)).

## HTTP status codes

The TES specification doesn't define its error responses. TESK API answers
with these status codes:

Status code | Meaning
--- | ---
200 | OK: successful request
400 | Bad request: validation error, cancellation of a task that doesn't run, a page token that isn't valid (also one of another list scope, see [Further operations](access-control.md#further-operations))
401 | Unauthorized: with the `auth` profile, no access token in the request, or an invalid one: one that fails a check of [Token validation](access-control.md#token-validation), e.g. of an unknown issuer, with a wrong audience, expired, or delegated (see [Token validation](access-control.md#token-validation) for the `WWW-Authenticate` header and the body); on create also a token that the user info endpoint refuses (see [Decision service](access-control.md#decision-service))
403 | Forbidden: the caller may not do this (with the `auth` profile, the decision service denies creating the task; see [Decision service](access-control.md#decision-service); or, with cancelling switched on, it denies cancelling a task that the caller may get, see [Further operations](access-control.md#further-operations))
404 | Not found: no task with this ID, or a task of another caller (with the `auth` profile also one created before 2.1.0, see [Task creators](access-control.md#task-creators)); with getting or cancelling switched on, also a task that the decision service doesn't let the caller get or cancel
500 | Something else went wrong (possibly the configuration)
503 | Service unavailable: with the `auth` profile, the access token can't be checked now, because the keys of its issuer can't be fetched (see [Token validation](access-control.md#token-validation)), or, on create, the decision service or the user info endpoint gives no answer that TESK API can use (see [Decision service](access-control.md#decision-service)), or, on a switched-on get, list or cancel that fails closed, the decision service gives no answer that TESK API can use (a denied cancel asks about getting the task as well, which follows the failure setting of get; see [Further operations](access-control.md#further-operations)); try again later. Since 2.1.0
