# Upgrading

## To the next release

- **Service info reports the running version.** If the service-info file
  (`TESK_API_SERVICE_INFO_LOCATION`) sets no `version` (or an empty one),
  service info reports the version of the running TESK API, so it stays
  right after an upgrade of only the image (e.g., by an automatic patch
  upgrade). The built-in file no longer sets one. A `version` in your file
  still wins: remove it from your file to get the running version (the Helm
  chart of TESK leaves it out for tesk-api releases with this change,
  [TESK#354](https://github.com/elixir-cloud-aai/TESK/issues/354)). The
  version of the build is the one in `pom.xml`: pre-release images (e.g.
  `X.Y.Zrc1`) report `X.Y.Z`, and images built from `dev` the last release;
  set `version` in your file if you run those and need the exact tag.
- **Spring Boot 4.2 (security).** TESK API runs on Spring Boot 4.2.1
  (fixes CVE-2026-59414) with Tomcat 11.0.30 (fixes CVE-2026-118028).
  TESK API doesn't use the affected parts of either. There is nothing to
  change, but two things to know:

    * Behind a reverse proxy, keep using
      `SERVER_FORWARD_HEADERS_STRATEGY`. Spring Boot has a new name
      for it (`SERVER_REQUEST_HEADER_FORWARDED_STRATEGY`) and deprecates the
      old one, but TESK API sets the old one, and doesn't start if both are
      set.
    * With the Swagger UI on, the redirect from `/` to it has a relative
      `Location` (`swagger-ui/index.html`) instead of an absolute URL.

## To 2.1.1

Nothing to change: 2.1.1 fixes how task states are derived from
Kubernetes jobs (a task whose taskmaster's job is just finishing is no
longer reported as `SYSTEM_ERROR`) and has the settings of 2.1.0. Upgrade
from 2.0.0 or earlier as described in [To 2.1.0](#to-210).

## To 2.1.0

- **Authentication with the token validator (breaking, security).** TESK
  API checks every access token itself, against the keys of the configured
  issuers, and no longer calls the user info endpoint of the provider
  ([#227](https://github.com/elixir-cloud-aai/tesk-api/issues/227); see
  [Token validation](access-control.md#token-validation)):

    * **The default profile is `auth`** (before: `noauth`). TESK API doesn't
      start with it unless at least one issuer is set. To run without
      authentication, set `SPRING_PROFILES_ACTIVE=noauth` explicitly (TESK
      API logs a warning at startup); only for installations that nobody else
      can reach.
    * **New settings** (`tesk.api.auth.*`, see
      [Settings](access-control.md#settings)): the issuers
      (`TESK_API_AUTH_ISSUERS_<i>_URL`), the audiences of users' tokens per
      issuer (`…_AUDIENCES`: the client IDs of your front ends, e.g. a portal
      and the Swagger UI, `TESK_API_SWAGGER_OAUTH_CLIENT_ID`), and the service
      clients per issuer (`…_SERVICECLIENTS_<j>_CLIENTID`). User tokens are now
      refused unless they are JWT access tokens (`typ` `at+jwt`) of a
      configured issuer with one of its audiences: check that your provider
      issues such tokens to your front ends before you upgrade (LS Login
      does).
    * **`SECURITY_OAUTH2_RESOURCE_USER_INFO_URI` is ignored**; remove it.
    * **The service clients' settings are removed**, and with one of them
      still set (also to an empty value: remove them), in any profile, TESK
      API doesn't start, and names the setting with what replaces it:

        Removed (`TESK_API_AUTHORISATION_SERVICE_CLIENTS_…`) | Replaced by
        --- | ---
        `…_ENABLED` | nothing: listing a client accepts its tokens
        `…_ISSUER` | `TESK_API_AUTH_ISSUERS_<i>_URL`
        `…_CLIENTS` (JSON, also `…_CLIENT_IDS` and `…_AUDIENCE` of 2.0.0) | `TESK_API_AUTH_ISSUERS_<i>_SERVICECLIENTS_<j>_CLIENTID`, and `…_ALLOWANYAUDIENCE` instead of `allowAnyAudience`
        `…_JWKS_URI` | `TESK_API_AUTH_ISSUERS_<i>_JWKSURI`
        `…_CLIENT_CLAIM` | `TESK_API_AUTH_ISSUERS_<i>_CLIENTCLAIM`
        `…_REQUIRE_ACCESS_TOKEN_TYPE` | `TESK_API_AUTH_REQUIRE_ACCESS_TOKEN_TYPE` (for all tokens)
        `…_REQUIRE_CLIENT_SUBJECT` | nothing: a client's own token has the client ID as `sub`
        `…_CLOCK_SKEW_SECONDS` | `TESK_API_AUTH_CLOCK_SKEW_SECONDS` (for all tokens)

        For example:

        ```bash
        # 2.0.0
        TESK_API_AUTHORISATION_SERVICE_CLIENTS_ENABLED=true
        TESK_API_AUTHORISATION_SERVICE_CLIENTS_ISSUER=https://login.aai.lifescience-ri.eu/oidc/
        TESK_API_AUTHORISATION_SERVICE_CLIENTS_CLIENT_IDS=gateway
        TESK_API_AUTHORISATION_SERVICE_CLIENTS_AUDIENCE=https://tesk.example.org
        # 2.1.0
        TESK_API_AUTH_ISSUERS_0_URL=https://login.aai.lifescience-ri.eu/oidc/
        TESK_API_AUTH_ISSUERS_0_AUDIENCES=<portal client ID>
        TESK_API_AUTH_ISSUERS_0_SERVICECLIENTS_0_CLIENTID=gateway
        ```

        With the `auth` profile, service clients listed under no issuer
        (`TESK_API_AUTH_SERVICE_CLIENTS_*`) stop TESK API from starting too.
    * **Audiences of service clients:** a client's own token is accepted only
      with the client's own ID in its `aud` (before: any of the audiences
      listed for it, or any audience without `…_AUDIENCE`). Register each
      service client at your provider so that its tokens name its own client
      ID as audience. `…_ALLOWANYAUDIENCE=true` accepts the client's tokens
      whatever their audience, but also tokens meant for other services (so
      a token leaked from or replayed by another service works at TESK API):
      use it only for testing or while setting up a federation, not in
      production (TESK API logs a warning at startup for each such client;
      see [Trust implications](access-control.md#trust-implications)).
    * **Owners are `<iss>|<sub>`.** Callers are identified by the issuer and
      the subject of their token together, for users and service clients
      alike (see [Task creators](access-control.md#task-creators)); new tasks
      record that owner ID. **Tasks from before the redesign are unreachable
      (`404`); delete them.** Tasks created by earlier versions record the
      bare `sub`, belong to nobody, and are missing from lists, and there is
      no migration. Upgrade when no tasks run, or let running tasks end
      first. Then list the tasks and their creators with `kubectl get jobs
      -n <namespace> -l job-type=taskmaster --output
      custom-columns='NAME:.metadata.name,CREATOR:.metadata.annotations.creator-user-id'`,
      and delete those whose creator has no `|` (or none) by name, with
      their executors' jobs and ConfigMaps (see "Deleted tasks" under [To
      1.2.0](#to-120)), once nobody needs them, except those of
      `anonymousUser`: with `noauth`, the owner stays `anonymousUser`, and
      its tasks stay reachable with `noauth`.
    * **`503 Service Unavailable`** answers a token whose issuer's keys
      can't be fetched (before: `401 Unauthorized`), so that clients retry.
    * **Tokens are ignored on public endpoints:** service info (unless
      `TESK_API_SERVICE_INFO_PUBLIC` is `false`), the API description and the
      Swagger UI answer with any token as without one (before: `401` with an
      invalid token).
    * **Delegated tokens** (with an `act` claim, from a token exchange) are
      refused (`401`), until a later release accepts them.

    For a downgrade to 2.0.0, restore the former settings, and the profile
    `auth` if you used it; tasks created by 2.1.0 belong to nobody there.
    During a rolling update, pods of 2.0.0 still check tokens at the user
    info endpoint and stamp new tasks with the bare `sub`: tasks that they
    create during the rollout are unreachable afterwards, like older ones.
    Update with the `Recreate` strategy, or when nobody creates tasks, to
    avoid that; the new rules hold once the rollout has completed. With the Helm chart of TESK, use a chart
    release that renders the new settings.
- **Group model removed (breaking, security).** TESK API has no groups,
  teams, team admins or super admins any more, and no rights from a claim
  of the user info
  ([#225](https://github.com/elixir-cloud-aai/tesk-api/issues/225); see
  [Authorisation](access-control.md#authorisation)). With the `auth`
  profile:

    * a decision service (AuthZEN, e.g.
      [tes-authz](https://github.com/elixir-cloud-aai/tes-authz)) decides who
      may create tasks, users and service clients alike: TESK API doesn't
      start without `TESK_API_AUTHZ_DECISIONSERVICE_URL`. Deploy one with a
      policy that allows those who created tasks before (e.g. members of
      your groups, by `eduperson_entitlement` in
      `TESK_API_AUTHZ_DECISIONSERVICE_CLAIMS`) before you upgrade; see
      [Decision service](access-control.md#decision-service);
    * every caller gets, lists and cancels only the tasks that it created,
      whatever its groups: requests for other users' tasks give `404 Not
      Found`, as for missing tasks (before: `403 Forbidden`), and lists
      leave them out. Handle stuck or abusive tasks through Kubernetes (e.g.
      with `kubectl`). If you need more (e.g. an admin view), you can let
      the decision service decide getting, listing and cancelling, each on
      its own (`TESK_API_AUTHZ_OPERATIONS`, failing closed or open with
      `TESK_API_AUTHZ_FAILURE_<OPERATION>`), with a policy of your own; see
      [Further operations](access-control.md#further-operations). The
      default (`create` only) keeps the rule above, and a decision service
      that is down then blocks creating tasks only;
    * tasks created before 1.2.0, which have only the old creator label
      `creator-user-id`, belong to nobody: there is no migration (nor for
      later tasks, see above);
    * the tag `GROUP_NAME` is a tag like any other, new tasks get no label or
      annotation `creator-group-name`, and `logs[0].metadata` has no
      `GROUP_NAME`.

    All settings of the group model are removed:
    `TESK_API_AUTHORISATION_GROUPS_CLAIM`, `…_GROUP_PREFIX`,
    `…_GROUP_SUFFIX`, `…_DELIMITER`, `…_PARENT_GROUP`, `…_ENV_SUBGROUP`,
    `…_BASE_GROUP`, `…_ADMIN_SUBGROUP`, `…_CLAIM_ENABLED`, `…_CLAIM_NAME`,
    `…_CLAIM_VALUES`, `…_LEGACY_USER_LABELS` and `…_TASK_VISIBILITY`, and
    any other setting under `tesk.api.authorisation` (the service clients'
    too, see above). With one of them still set,
    in any profile (also to an empty value: remove them), TESK API doesn't
    start, and names the setting. With the Helm chart of TESK, use a chart
    release that no longer renders them.

    With the `noauth` profile, every caller is `anonymousUser`, the creator
    of all tasks created without authentication, and gets, lists and
    cancels only those: tasks created with the `auth` profile are no longer
    visible with `noauth`. During a rolling update, pods of the old version
    still answer with the group rules: the new rules hold once the rollout
    has completed. For a downgrade, restore the removed settings; tasks
    created meanwhile have no team.
- **`/v2/api-docs` is gone.** The alias of the API description at its
  former path, deprecated in 2.0.0, is removed
  ([#188](https://github.com/elixir-cloud-aai/tesk-api/issues/188)):
  `/v2/api-docs` gives `404 Not Found`, or with the `auth` profile `401
  Unauthorized` without a token, as any other unknown path. Point tools and
  clients that still read it to `/v3/api-docs` (JSON) or
  `/v3/api-docs.yaml` (YAML), which serve the same OpenAPI 3.1 description
  as before.

- **Resources of the taskmaster (behaviour change).** The taskmaster's
  container requests CPU 100m and memory 128Mi, and is limited to CPU 500m
  and memory 256Mi (before: no requests or limits, or a `LimitRange`'s
  defaults), so that it is admitted in namespaces with a CPU quota
  ([#209](https://github.com/elixir-cloud-aai/tesk-api/issues/209)). A
  taskmaster uses about 80 MB; check the limits against your largest tasks,
  and change them with `TESK_API_TASKMASTER_RESOURCES`, or set it to `{}`
  for none (see [Configuration](configuration.md#pod-security-and-resources)).
  In namespaces with a `LimitRange` whose minimum is above these requests or
  whose maximum is below these limits, set them to fit: otherwise Kubernetes
  refuses the taskmaster's pod and tasks stay `QUEUED`.
- **Default CPU of executors (behaviour change).** Executors of tasks that
  set no `resources.cpu_cores` request and are limited to 1 CPU (before:
  none, or a `LimitRange`'s defaults). Change it with
  `TESK_API_TASKMASTER_EXECUTOR_DEFAULT_CPU`, or set it to an empty value
  for none. In namespaces with a `LimitRange` whose CPU maximum is below 1
  (or minimum above 1), lower (or raise) it, or set it empty: otherwise
  Kubernetes refuses these executors, and their tasks end in
  `SYSTEM_ERROR`.
- **Memory limits of executors (behaviour change).** Executors of tasks that
  set `resources.ram_gb` get it as the memory limit too, also with
  `resources.cpu_cores` (before: only without `cpu_cores`, when the
  taskmaster set the limits to the requests; with `cpu_cores`, there was no
  memory limit, or a `LimitRange`'s default, which could be below the
  request, so that the executor never started; see
  [tesk-core#160](https://github.com/elixir-cloud-aai/tesk-core/issues/160),
  [#234](https://github.com/elixir-cloud-aai/tesk-api/issues/234) and
  [Limit ranges](configuration.md#limit-ranges)).
- **Security contexts.** New settings give the taskmaster's and the
  executors' pods and containers security contexts, e.g. for namespaces
  that enforce the `restricted` Pod Security Standard
  ([#209](https://github.com/elixir-cloud-aai/tesk-api/issues/209); see
  [Restricted clusters](configuration.md#restricted-clusters)). They are
  unset by default, and the pods' security contexts stay as they were. In
  such namespaces, the filers need taskmaster 0.12.0 or later (the new
  default is 0.13.0, see below). The
  executors' pod security context from the ConfigMap `CONFIGMAP` still
  works; the new setting goes on top of it.
- **Taskmaster and filer of tesk-core 0.13.0 (behaviour change).** Without
  other settings, TESK API runs the taskmaster
  `docker.io/elixircloud/tesk-core-taskmaster:0.13.0` and the filer
  `docker.io/elixircloud/tesk-core-filer:0.13.0` instead of 0.11.0
  ([#211](https://github.com/elixir-cloud-aai/tesk-api/issues/211)), so
  that the features that need tesk-core 0.12.0 or later (e.g.
  `ignore_error`, output file logs, filers in restricted namespaces) and the
  resource limits of the filers work by default. Deployments that set
  `TESK_API_TASKMASTER_IMAGE_VERSION` and
  `TESK_API_TASKMASTER_FILER_IMAGE_VERSION` (e.g. with the Helm chart of
  TESK) keep their versions. Before you move to 0.13.0, read the [upgrade
  notes of tesk-core](https://tesk.readthedocs.io/en/latest/tesk-core/upgrading/#0130)
  (from 0.11.0, also those of 0.12.0); in short:
    - `ram_gb` is a hard memory limit also for tasks that set `cpu_cores`:
      executors that use more memory than their task's `ram_gb` are
      stopped (`OOMKilled`), and the task ends in `EXECUTOR_ERROR`.
    - The filers request CPU 100m and memory 128Mi and are limited to CPU
      1 and memory 512Mi by default (before: none, or a `LimitRange`'s
      defaults). In namespaces with a `LimitRange` whose minimum is above
      these requests, whose maximum is below these limits, or whose
      maximum ratio of limit to request is below theirs (10 for CPU, 4 for
      memory), or for transfers that need more CPU, set the taskmaster's `FILER_RESOURCES`
      (`TESK_API_TASKMASTER_ENVIRONMENT_FILER_RESOURCES`, `{}` for none;
      see [CPU quotas](configuration.md#cpu-quotas)).
    - From 1.2.0, upgrade in the order of [To 2.0.0](#to-200) ("Upgrade
      order for filer labels"): while replicas of TESK API 1.2.0 still
      serve requests, keep both `TESK_API_TASKMASTER_IMAGE_VERSION` and
      `TESK_API_TASKMASTER_FILER_IMAGE_VERSION` at your current version
      (the taskmaster passes its settings on to the filer, so upgrade both
      images together), or use the `Recreate` strategy. From 2.0.0, nothing
      to do.

## To 2.0.0

From 1.2.0, deployments may have to check their JVM options, the order in
which they upgrade TESK API and the taskmaster, and the taskmaster's rights;
the new options are off by default. TESK API 2.0.0 accepts the task fields,
list filters and states of TES 1.1, and clients may notice changed answers:
read all of the items below before you upgrade.

- **Java 21.** The image runs TESK API on Java 21 instead of Java 8 (see
  [Deployment](deployment.md)). If you pass options to the JVM in
  `JAVA_OPTS`, check that Java 21 still accepts them: options that it
  removed (e.g. `-XX:MaxPermSize`, `-XX:+UseConcMarkSweepGC`,
  `-XX:+UseCGroupMemoryLimitForHeap`) stop the JVM
  at startup. Without `JAVA_OPTS`, nothing changes.
- **Spring Boot 4.** TESK API runs on Spring Boot 4.1 (Spring Framework 7,
  Spring Security 7, Jackson 3) instead of 2.7, which is out of support. Its
  own settings (see [Configuration](configuration.md)) and the API stay as
  they were, apart from the items below. If your deployment sets properties
  of Spring Boot itself (e.g. `SERVER_*`, `SPRING_*`, `MANAGEMENT_*`), check
  them against the migration guides of [Spring Boot
  3.0](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-3.0-Migration-Guide)
  and [4.0](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide):
  renamed or removed properties are ignored. The timestamps of the log lines
  are in ISO 8601 format (e.g. `2026-11-15T19:22:01.123+01:00`).
- **API description at `/v3/api-docs`.** The API description is OpenAPI 3.1
  at `/v3/api-docs` (and as YAML at `/v3/api-docs.yaml`; generated by
  springdoc-openapi instead of Springfox),
  instead of Swagger 2.0 at `/v2/api-docs`. `/v2/api-docs` serves the same
  OpenAPI 3.1 description in 2.0.0, so that its users can move; 2.1.0
  removes it (see [To 2.1.0](#to-210)). Point
  tools and clients that read the description to `/v3/api-docs`, and check
  those that read Swagger 2.0 or generate code from it (schema names, e.g.
  `TesInput`, and the layout differ). The paths, fields and status codes it
  describes are the same. The server URL in the description (which the
  Swagger UI uses for "Try it out") comes from the request, with the
  `X-Forwarded-*` headers of a reverse proxy (see "Forwarded headers"
  below).
- **Forwarded headers.** TESK API takes the scheme, host and port of
  requests from the `X-Forwarded-Proto`, `-Host` and `-Port` headers, and
  the client address from `X-Forwarded-For`, if the request comes from an
  internal address (e.g. `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`,
  loopback), now also outside Kubernetes (e.g. Docker behind nginx): the
  new default `SERVER_FORWARD_HEADERS_STRATEGY=native` replaces the property
  `server.use-forward-headers`, which Spring Boot no longer reads. Behind
  a proxy that terminates TLS and sends `X-Forwarded-Proto: https`, answers
  with the `auth` profile then also carry Spring Security's
  `Strict-Transport-Security` header (one year, `includeSubDomains`). In
  Kubernetes, Spring Boot already did both; up to 1.2.0, Springfox also
  read `X-Forwarded-Host` of any client for the API description. If your
  proxy has a public address, set `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`
  to ranges that contain it. If clients reach TESK API from internal
  addresses without a proxy (e.g. through a port that Docker publishes, as
  the requests then come from the Docker bridge), they can set these headers
  themselves; this changes only what TESK API answers them (e.g. the server
  URL in their API description). Set `SERVER_FORWARD_HEADERS_STRATEGY=none` to
  ignore the headers (see [Configuration](configuration.md)).
- **Swagger UI configuration.** With the Swagger UI on, its configuration
  is at `/v3/api-docs/swagger-config` instead of `/swagger-resources`; the
  Swagger UI itself (`/swagger-ui/index.html`), the redirect from `/` and
  the redirect URL of its OpenID Connect client
  (`/swagger-ui/oauth2-redirect.html`) stay. The paths of Springfox
  (`/swagger-resources/**`, `/configuration/**`) are gone: with the `auth`
  profile, a request without a token gets `401 Unauthorized` for them
  instead of `404 Not Found`, as for other unknown paths.
- **Messages for unreadable JSON.** The status codes for request bodies that
  aren't valid JSON or don't match the task's fields stay (`400 Bad
  Request`), but the messages come from Jackson 3 and may be worded
  differently (e.g. `Unrecognized property "unknown"` instead of
  `Unrecognized field "unknown"`). Don't parse them.
- **Upgrade order for filer labels.** A single task's executors are its
  jobs with both labels `taskmaster-name=<task>` and `job-type=executor`
  (before: `taskmaster-name` only). Taskmasters of tesk-core releases with
  [tesk-core#147](https://github.com/elixir-cloud-aai/tesk-core/issues/147)
  (0.12.0 and later) also give the filers' jobs the label `taskmaster-name`. Upgrade TESK API
  to this release first, and set the taskmaster to such a release
  (`TESK_API_TASKMASTER_IMAGE_VERSION`, see
  [Configuration](configuration.md)) only once no older replica of TESK API
  serves requests: in a second deployment after the rollout has finished,
  or in the same one with the `Recreate` strategy. An older TESK API with
  such a
  taskmaster takes the inputs filer's job for the outputs filer's job on
  `GET /tasks/{id}` and `POST /tasks/{id}:cancel`: a task whose taskmaster
  stopped before the outputs filer after an ignored executor failure is
  `COMPLETE` instead of `SYSTEM_ERROR`, and a task whose inputs filer
  failed is `SYSTEM_ERROR` while its taskmaster still runs. `GET /tasks`
  isn't affected. With older taskmasters, nothing changes.
- **TES 1.1 fields.** `outputs[].path_prefix`, `inputs[].streamable`,
  `executors[].ignore_error` and `resources.backend_parameters_strict` are
  accepted instead of being refused as unknown fields, with one exception
  that is refused with `400 Bad Request`, as TESK can't do what it asks:
  `backend_parameters_strict: true` with `backend_parameters` (see [TES 1.1
  fields](api.md#tes-11-fields)).
- **`ignore_error`.** `executors[].ignore_error: true` is accepted rather
  than refused with `400 Bad Request` (see [TES 1.1
  fields](api.md#tes-11-fields)). It needs a taskmaster that goes on after
  such an executor fails
  ([tesk-core#142](https://github.com/elixir-cloud-aai/tesk-core/issues/142)):
  set the taskmaster image to such a release
  (`TESK_API_TASKMASTER_IMAGE_VERSION`, see
  [Configuration](configuration.md)) once this TESK API runs, not before
  (see "Upgrade order for filer labels" above, as such a release may also
  label the filers' jobs). An older taskmaster stops at the
  failure: the task then ends `SYSTEM_ERROR`, unless the failed executor was
  the last one and the task has no outputs, which completes as asked.
- **Wildcards without `path_prefix`.** An output whose `path` has wildcards
  (`*`, `?`, `[`) but no `path_prefix` is refused with `400 Bad Request`,
  unless its `url` is a `file:` URL or has no scheme, as TES 1.1 requires
  `path_prefix` for such outputs (see [TES 1.1 fields](api.md#tes-11-fields)).
  Before, such a task ran, and its output then failed or uploaded nothing
  useful. Clients that send such outputs to other URLs set `path_prefix`,
  e.g. to the part of `path` before its first wildcard. Uploading the
  matches of a pattern needs a taskmaster whose filer supports `path_prefix`
  ([tesk-core#134](https://github.com/elixir-cloud-aai/tesk-core/pull/134)).
- **Output file logs.** `logs[0].outputs` lists the uploaded files (see
  [Output file logs](api.md#output-file-logs)) once the taskmaster and the
  filer are of a tesk-core release with
  [tesk-core#144](https://github.com/elixir-cloud-aai/tesk-core/issues/144)
  (set `TESK_API_TASKMASTER_IMAGE_VERSION` and
  `TESK_API_TASKMASTER_FILER_IMAGE_VERSION` to it, if the default isn't
  such a release). With older images, it stays empty, as before. TESK API
  needs no new permissions. The taskmaster needs `patch` on `jobs` and
  `get` on `pods/log` (see [Deployment](deployment.md)): TESK's Helm chart
  grants both; if you manage the taskmaster's role yourself, check that it
  has them, or the array stays empty. `GET /tasks` reads only the filers'
  jobs of the page's tasks, by the label `taskmaster-name` of taskmasters of
  tesk-core 0.12.0 and later; while a task of the page has inputs, outputs
  or volumes but no labelled filer job (e.g. one started by an older
  taskmaster), it also reads the unlabelled filers' jobs of the namespace,
  in one more request (see [Output file logs](api.md#output-file-logs)).
  Deleting the tasks of older taskmasters (e.g. with the taskmaster's TTL)
  makes that request return nothing.
- **Default page size.** `GET /tasks` without `page_size` returns at most
  256 tasks per page, as TES specifies, with a `next_page_token` if there
  are more (see [Listing tasks](api.md#listing-tasks)). Before, it returned
  all tasks at once. Clients that don't pass `page_size` must follow
  `next_page_token`, or pass a `page_size` of up to 2048.
- **`CANCELING` and `PREEMPTED`.** A cancelled task is `CANCELING` while a
  pod of its taskmaster, executors or outputs filer is still running, and
  `CANCELED` only once they have ended; a task whose failed executors were
  all disrupted by Kubernetes (preemption, eviction, node pressure, taints) is
  `PREEMPTED` instead of `EXECUTOR_ERROR` (see [Getting
  tasks](index.md#getting-tasks)). Clients that wait for `CANCELED` after a
  cancel request wait until the pods have ended; clients that know only the
  states of TES 1.0 must accept the new ones.
- **`backend_parameters`.** They are no longer stored or returned, also for
  tasks created by earlier versions; with the view `FULL`, a task lists the
  keys it ignored in `logs[0].system_logs` (only tasks created by 2.0.0 or
  later: earlier versions recorded no ignored keys, so their tasks list
  none).
  Service info lists `tesResources_backend_parameters` (always `[]`); keep
  it at `[]` in your own service info file, if you use one.
- **Service info.** `type.version` is `1.1.0` instead of `1.0.0`. If you
  use your own file (`TESK_API_SERVICE_INFO_LOCATION`), update `type.version`
  and `version` there, too.
- **Inputs without a source.** An input with neither a `url` (that isn't
  blank) nor a `content` (that isn't empty) is still refused with `400 Bad
  Request`, but the message now names the check:
  `Field 'inputs[0].urlOrContentGiven' URL or content required` instead of
  `Field 'inputs[0]' URL or content required`. The messages are meant for
  people; clients should rely on the status code, not on their text.
- **Token validation.** TESK API validates access tokens with the resource
  server of Spring Security instead of Spring Security OAuth, which is end
  of life. Deployments need no change if
  `SECURITY_OAUTH2_RESOURCE_USER_INFO_URI` is an absolute `http` or
  `https` URL: it keeps its name and meaning. TESK API reads none of the other `security.oauth2.*` settings of
  Spring Security OAuth (e.g. `security.oauth2.resource.token-info-uri`),
  which it never documented. Clients may notice (see [Token
  validation](access-control.md#token-validation)):
    - The token is taken from the `Authorization: Bearer` header only; an
      `access_token` parameter in the URL or in a form is ignored, so such
      requests get `401 Unauthorized`. Send the token in the header.
    - For an invalid token, `error_description` and `message` of the
      `401` say `Invalid access token` instead of repeating the token.
    - A header with an empty token, or with characters that tokens can't
      have (e.g. spaces), is refused with `401` (`invalid_token`,
      `Bearer token is malformed`) without a call to the user info
      endpoint. Before, it was passed on to the endpoint.
    - A token whose user info has no `sub` (or a blank one) is refused with `401` instead
      of failing with `500 Internal Server Error`.
    - Without a valid token, a request that accepts no JSON (e.g.
      `Accept: text/plain`) gets `401` with the `WWW-Authenticate`
      header and no body.
    - A user whose groups claim is `null` has no group authorities; before,
      they had one named `null`.
- **User info endpoint.** TESK API waits at most 10 seconds to connect to
  the user info endpoint and 30 seconds for each read of its answer, and then refuses
  the token (before, it waited without limit). It doesn't start if
  `SECURITY_OAUTH2_RESOURCE_USER_INFO_URI` isn't an absolute `http` or
  `https` URL with a host; before, it started and refused every
  token.
- **Kubernetes client.** TESK API has version 28 of the Kubernetes Java
  client instead of 11 (see [Deployment](deployment.md#kubernetes)), and
  SnakeYAML 2 instead of 1.33. Nothing changes for deployments: it needs the
  same rights, and works with the same Kubernetes versions. The jobs,
  ConfigMaps and Secrets that it creates list empty fields (e.g. `args: []`),
  which Kubernetes treats as unset; the taskmaster's input stays as it
  was. Run outside a cluster with a token in its kubeconfig file (e.g.
  after `oc login`; not with client certificates), TESK API can now cancel
  tasks: it sent the token without its `Bearer` prefix in the patches,
  which Kubernetes refused. A task whose taskmaster
  job has no creation time has no `creation_time`, instead of the current
  time; Kubernetes sets it for every job, so this only matters for tests.
- **Tasks that can't be serialized.** If TESK API can't write a task as
  JSON for its taskmaster, creating the task fails with `500 Internal
  Server Error`; before, it logged the error and created a job without the
  task's JSON, which could neither run nor be read back. This doesn't
  happen with valid TES tasks.

New, off until you use them:

- tokens of allow-listed service clients
  (`TESK_API_AUTHORISATION_SERVICE_CLIENTS_*`, see [Tokens of
  services](access-control.md#tokens-of-services); in the Helm chart of TESK
  after 0.3.0: `auth.tokenClients`);
- CORS for browser clients of the origins listed in
  `TESK_API_CORS_ALLOWED_ORIGINS` (see [Cross-origin
  requests](configuration.md#cross-origin-requests-cors)); list only origins
  that you trust with your users' tokens;
- private executor images, an experimental workaround that needs `create`
  and `delete` on `secrets` (see [Private executor
  images](api.md#private-executor-images) and [Deployment](deployment.md)).

## To 1.2.0

From 1.1.0, deployments may have to change their configuration, the rights
of TESK API in Kubernetes and the order of the upgrade, and clients may
notice changed answers: read all of the items below before you upgrade.
What's new:

- **Creator labels.** New tasks record their creator in the label
  `creator-user-hash` (a hash of the user's `sub`) and the annotation
  `creator-user-id` (the `sub` itself) instead of the label
  `creator-user-id` (the `sub` with `@` replaced by `_`), so that any `sub`
  works, also one longer than 63 characters or with characters that labels
  don't allow, and different IDs are told apart (see [Task
  creators](access-control.md#task-creators)). `logs[0].metadata.USER_ID`
  shows the `sub` unchanged (e.g. `user@example.org` instead of
  `user_example.org`). Tasks created before the upgrade keep the old label:
  team admins and super admins see them as before (until 2.1.0, see [To
  2.1.0](#to-210) for owner-only visibility), but their creators can no
  longer list, get or cancel them. What to do:
    - Upgrade when no tasks run, or let running tasks end first; if you want
      their creators to keep access for a while, set
      `TESK_API_AUTHORISATION_LEGACY_USER_LABELS=true` (in the Helm chart
      of TESK: `auth.legacyUserLabels`, from chart 0.3.0). Turn it off again
      once the old tasks
      are no longer needed (e.g. after the taskmaster's `TASK_TTL_SECONDS`).
    - List the old tasks with `kubectl get jobs -n <namespace> -l
      'job-type=taskmaster,creator-user-id,!creator-user-hash'`. The old
      label can't be converted exactly, because its value doesn't tell
      whether a `_` was an `@`. (Kubernetes can't select by annotations:
      an object that also has the annotation `creator-user-id` shows up
      here too, but TESK API doesn't count it as old.) Delete the old tasks that are no longer
      needed by name (`kubectl delete jobs -n <namespace> <name>`).
      `kubectl delete jobs -n <namespace> -l
      'creator-user-id,!creator-user-hash'` deletes all old tasks at once,
      running ones included, with their executors' jobs, which carry the
      same label; `kubectl delete configmaps -n <namespace> -l
      'creator-user-id,!creator-user-hash'` deletes their ConfigMaps (see
      "Deleted tasks" below).
    - With several replicas of TESK API, a rolling update runs old and new
      replicas side by side for a while: each one doesn't match the tasks
      created by the other to their creators, so creators can get `403
      Forbidden` for their newest tasks until the update completes. Update
      with the `Recreate` strategy to avoid that, or accept the short
      window.
    - The taskmaster (tesk-core) doesn't read these labels: it copies the
      executors' jobs, with their labels and annotations, as TESK API
      prepares them, so it needs no change.
    - An older TESK API (e.g. after a rollback) doesn't match tasks created
      by this one to their creators, as it doesn't know the new label.

- **Task states from all jobs.** The state of a task comes from all its jobs
  (see [Getting tasks](index.md#getting-tasks)). An executor's job that
  failed, whichever executor it is, gives `EXECUTOR_ERROR`, also with the
  job condition `FailureTarget` (Kubernetes 1.31 and later). A task is
  `COMPLETE` only if the jobs of all its executors completed; if one is
  missing, the task is `SYSTEM_ERROR`. Before, the state came from the last
  executor job that existed, so that a task whose last executor's job was
  deleted could be `COMPLETE`.
- **Executors aren't retried.** Executor jobs get `backoffLimit: 0` (before:
  Kubernetes' default of 6 retries), unless the taskmaster's environment sets
  `EXECUTOR_BACKOFF_LIMIT`. TESK's Helm chart sets it from
  `tesk.executorRetries` (2 by default), so chart deployments keep that
  limit; set it to 0 for single runs.
- **Cancelling ended tasks.** `POST /tasks/{id}:cancel` reads all jobs of
  the task, as `GET` does, so a task whose executor failed while the
  taskmaster still runs can't be cancelled any more (`400 Bad Request`).
- **Upgrade order.** Upgrade TESK API first, then the taskmaster
  ([tesk-core](https://github.com/elixir-cloud-aai/tesk-core)) to v0.11.0 or
  later, which keeps failed jobs (see
  [tesk-core#98](https://github.com/elixir-cloud-aai/tesk-core/issues/98)).
  The Helm chart of TESK upgrades both at once (from chart 0.3.0, which sets
  both versions); tasks running during the upgrade still keep the taskmaster
  they were started with. While only one of them is upgraded:
    - This TESK API with an older taskmaster reports a task whose last
      executor's job the taskmaster deleted (because its pod couldn't pull
      its image) as `SYSTEM_ERROR`, instead of `COMPLETE`.
    - An older TESK API with the newer taskmaster reports a failed executor
      as `EXECUTOR_ERROR`. For a few seconds after Kubernetes sets
      `FailureTarget`, before it counts the failed pod, the older TESK API
      can report `QUEUED` or `SYSTEM_ERROR`; clients that take
      `SYSTEM_ERROR` as final keep it.
- **Output file logs.** With the views `BASIC` and `FULL`, a task's
  `logs[0].outputs` is an empty array (`[]`), as the TES specification
  requires the field; before, it was left out. TESK API still doesn't list
  the uploaded files (see [Output file logs](api.md#output-file-logs)).
  `logs` sent with a new task are ignored. Before, they came back in front
  of TESK's own log: `BASIC` and `FULL` showed them as `logs[0]`, the access
  check of `GET /tasks/{id}` read the user and group from them (so the
  creator of a task could show it to other users or hide it from the
  managers of its group), and a task whose sent log had no `metadata`
  failed with `500`.
- **Filtering tasks by name.** `GET /tasks` supports `name_prefix` (see
  [Listing tasks](api.md#listing-tasks)); before, it was ignored. Pages
  can be shorter than `page_size`, even empty, with a `next_page_token`.
- **Paging parameters checked.** `GET /tasks` refuses a `page_size` below 1
  or above 2048 with `400 Bad Request` (see [Listing
  tasks](api.md#listing-tasks)); before, any number was accepted, and
  numbers beyond the range of an `int` wrapped around. An expired or
  malformed `page_token` is refused with `400 Bad Request` instead of `500
  Internal Server Error`, with a message that names the parameter but not
  its value. Clients that page with more than 2048 tasks need to lower
  `page_size`. A request parameter of the wrong type (e.g. `page_size=abc`)
  is refused, as before, with `400 Bad Request`, but its message now names
  the parameter instead of repeating the value.
- **Task cancellation response.** `POST /tasks/{id}:cancel` answers a
  successful cancellation with an empty JSON object (`{}`, `Content-Type:
  application/json`), as the TES specification defines, instead of an empty
  body. Clients that checked for an empty body need to accept `{}`.
- **Decimal CPU cores.** `resources.cpu_cores` accepts decimal numbers with
  up to 3 decimals, e.g. `0.5`, up to `999999.999` (see
  [API](api.md#resources)). Before, the decimal part was dropped silently, so
  that `0.5` set no CPU at all (`0`). Whole numbers up to `999999` work as
  before; numbers with more digits or decimals are refused with `400 Bad
  Request`. The API description (`/v2/api-docs`) now gives `cpu_cores` as a
  number instead of an integer.
- **Positive resources (behaviour change).** `resources.cpu_cores`,
  `ram_gb` and `disk_gb` must be positive, and `ram_gb` at least `0.000001`:
  `0`, negative and smaller numbers are refused with `400 Bad Request` (see
  [API](api.md#resources)). Before, TESK API didn't check them and passed
  them on to Kubernetes and the taskmaster. **A task with `0` for any of
  them, which was accepted before, is now refused**: clients that send `0`
  for "no requirement" need to leave the field out instead.
- **New tasks are queued.** Right after it was created, until Kubernetes
  has created the pod of its taskmaster's job, a task is `QUEUED`; before, it
  was `SYSTEM_ERROR` for that time, so that clients that polled a new task
  at once could take it for failed (see [Getting
  tasks](index.md#getting-tasks)). In one test on minikube, with 50 tasks
  created at once, this took about 4.5 seconds. A task whose taskmaster pod
  Kubernetes can't create (e.g. a used-up `ResourceQuota`, or a pod that an
  admission policy refuses) is `QUEUED` too now, instead of `SYSTEM_ERROR`,
  until the cause goes away or someone deletes the job: if you alert on
  `SYSTEM_ERROR` for such problems, watch the jobs' `FailedCreate` events
  instead.
- **Cancelling tasks that haven't started.** A task whose taskmaster isn't
  running yet (its pod is pending, or its job has no pod yet) can be
  cancelled: TESK API labels the job (and a pending pod) as cancelled and
  sets the job's `parallelism` to 0 and `activeDeadlineSeconds` to 1, so that
  Kubernetes removes its pods and fails the job (see [Cancelling a
  task](index.md#cancelling-a-task); this uses `patch` on `jobs`, which TESK
  API already needs). Before, a task with a pending pod was reported
  `CANCELED`, but its taskmaster started later all the same; a new task
  without a pod couldn't be cancelled (`400 Bad Request`). A taskmaster whose
  container is starting at the very moment of the request could still start
  until Kubernetes stops it
  ([tesk-core#132](https://github.com/elixir-cloud-aai/tesk-core/issues/132)).
- **Jobs without labels.** `GET /tasks/{id}` and `POST /tasks/{id}:cancel`
  (the requests that read a single task) answer `404 Not Found` for the name
  of a job without labels in the namespace, as for any job that isn't a
  taskmaster's job; before, they answered `500 Internal Server Error`.
- **RAM under any locale.** Tasks with `resources.ram_gb` are created also
  when the JVM's default locale writes numbers with a decimal comma (e.g.
  `de_DE`); before, creating them failed.
- **Kubernetes client logs.** `KubernetesClientWrapper` logs at `INFO`,
  like the rest of TESK API, so the calls of its Kubernetes client are no
  longer logged; before, it was set to `TRACE`, which logged its calls with
  their arguments and the objects it created or labelled (the tasks'
  Kubernetes objects, e.g. commands and environment variables). To log them
  again, for debugging, set
  `LOGGING_LEVEL_UK_AC_EBI_TSC_TESK_K8S_SERVICE=TRACE` (Spring Boot lowercases
  logger names from environment variables, so name the package, not the
  class).
- **Authorisation without groups.** With the `auth` profile, TESK API can
  authorise users by a claim of the user info instead of group membership
  (`TESK_API_AUTHORISATION_CLAIM_ENABLED`, `TESK_API_AUTHORISATION_CLAIM_NAME`
  and `TESK_API_AUTHORISATION_CLAIM_VALUES`; removed in 2.1.0 with the
  group model, see [To 2.1.0](#to-210)). It is off by
  default, so nothing changes unless you turn it on; read its security
  implications first. The Helm chart of TESK sets them with `auth.claim`
  (`enabled`, `name` and `values`; from chart 0.3.0).
- **Group names matched literally.** When TESK API recognises team and team
  admin groups, it compares the group settings
  (`TESK_API_AUTHORISATION_GROUP_PREFIX`, `…_PARENT_GROUP`,
  `…_ENV_SUBGROUP`, `…_BASE_GROUP`, `…_DELIMITER`, `…_ADMIN_SUBGROUP` and
  `…_GROUP_SUFFIX`) as plain text (these settings are removed in 2.1.0,
  see [To 2.1.0](#to-210)). Before, they were used as
  regular expressions, so that characters such as the `.` in the default
  prefix and suffix matched any character. With plain group names, as in the
  defaults, nothing changes. If a setting relied on a pattern (e.g. `(A|B)`
  or `.*`), it no longer matches: set the exact names instead.
- **Non-root image.** The image runs as the user `tesk` (UID 1000, group 0)
  instead of `root`, with the home directory `/home/tesk` (see
  [Deployment](deployment.md#image)). The Helm chart of TESK already runs it
  as UID 1000 when its security context is enabled (`tesk.securityContext`,
  the default). If you run the image yourself with a kubeconfig file, mount
  it to `/home/tesk/.kube/config` instead of `/root/.kube/config` (or set
  `KUBECONFIG`), and run it with your own UID in group 0
  (`--user "$(id -u):0"`) if only your user may read the file; if you mount
  other files, make sure that the container's user or group 0 can read them.
- **Deleted tasks.** The taskmaster's job owns the task's ConfigMap, so that
  Kubernetes deletes the ConfigMap with the job, e.g. after the TTL that the
  taskmaster can set (`TASK_TTL_SECONDS` of
  [tesk-core](https://github.com/elixir-cloud-aai/tesk-core)). TESK API now
  checks the ConfigMap in a dry run, then creates the job and the ConfigMap
  right after it; the job's pod waits for the ConfigMap. If the ConfigMap
  can't be created after all, TESK API deletes the job. It therefore needs
  two more rights (see [Deployment](deployment.md#kubernetes)), which TESK's
  Helm chart and Kubernetes' `edit` role already grant: `delete` on `jobs`,
  and `delete` on `configmaps` where the admission plugin
  `OwnerReferencesPermissionEnforcement` is on (e.g. on OpenShift). If you
  give TESK API its own role, add them before you upgrade: without `delete`
  on `configmaps` there, no task can be created (the request fails before
  the job is created); without `delete` on `jobs`, a job whose ConfigMap
  failed stays behind (see [Failures when creating a
  task](index.md#failures-when-creating-a-task)). Tasks whose
  job Kubernetes is deleting (it has a deletion timestamp) are gone: `GET
  /tasks/{id}` answers `404 Not Found` and `GET /tasks` leaves them out (see
  [Deleting tasks](index.md#deleting-tasks)); before, they could show up as
  `SYSTEM_ERROR` until Kubernetes removed the job. ConfigMaps of tasks
  created before the upgrade have no owner and stay until you delete them
  (e.g. those whose taskmaster's job no longer exists).
- **Swagger UI off by default.** TESK API no longer serves the Swagger UI and
  its static resources and configuration (`/swagger-resources`) unless
  `TESK_API_SWAGGER_UI_ENABLED` is `true`; the root path (`/`) then redirects
  to it as before. While it is off, these paths and `/` answer `404 Not
  Found`. The API description (`/v2/api-docs`) is served either way. If you or
  your users rely on the Swagger UI, e.g. for its built-in OpenID Connect
  client, set the variable in your deployment (see [API](api.md#swagger-ui));
  the Helm chart of TESK sets it with `tesk.swaggerUi.enabled` (from chart
  0.3.0). Turning it on serves the
  Swagger UI and its static resources publicly, also with the `auth` profile:
  turn it on only where it is needed.
- **Swagger UI client secret.** The Swagger UI is a public client: TESK API
  no longer passes it a client secret (in `/swagger-resources`), and
  `TESK_API_SWAGGER_OAUTH_CLIENT_SECRET` is deprecated and ignored; TESK API
  logs a warning at startup if it is set. Remove the setting, and register
  the Swagger UI's client at your identity provider as a public client
  (implicit grant, the default, or authorisation code without a secret; the
  latter needs an identity provider that allows it for public clients without
  PKCE). If a client secret was configured while the Swagger UI was on (always
  the case before 1.2.0, with the `auth` profile), rotate that secret at your
  identity provider.
- **Service info setting.** `TESK_API_SERVICE_INFO_PUBLIC` (`true` by
  default) keeps `GET` and `HEAD /service-info` public with the `auth`
  profile, as before; set it to `false` to require a valid token for them (see
  [Configuration](configuration.md#service-info)). The Helm chart of TESK sets
  it with `auth.serviceInfoPublic` (from chart 0.3.0), which needs TESK API
  1.2.0 or later.
- **TES version in service info.** The built-in `service-info.yaml` reports
  the type version as `"1.0.0"` instead of `"1.0"`. If you use your own
  file, quote its `type.version` (e.g. `version: '1.0.0'`): unquoted, YAML
  reads values like `1.0` as numbers.
- **Image.** The image is built from source on Eclipse Temurin 8 (Ubuntu)
  instead of the discontinued `openjdk:8-jdk-alpine`. Releases are published
  as `elixircloud/tesk-api:X.Y.Z` (and `latest`), signed with Sigstore and
  scanned before they are published; see [Deployment](deployment.md#image).
  If you mount files into the container or run it with a fixed user ID, check
  that these still fit the new base image.
- **Taskmaster and filer images.** Without other settings, TESK API runs
  the taskmaster `docker.io/elixircloud/tesk-core-taskmaster:0.11.0` and the
  filer `docker.io/elixircloud/tesk-core-filer:0.11.0`, the images that
  tesk-core publishes, instead of `eu.gcr.io/tes-wes/taskmaster:v0.10.0` and
  `eu.gcr.io/tes-wes/filer:v0.10.0` (see
  [Configuration](configuration.md)). The Helm chart of TESK sets its own.
- **Service info version.** The built-in `service-info.yaml` reports version
  `1.2.0`. If you use your own file (`TESK_API_SERVICE_INFO_LOCATION`), update
  its `version` yourself.

Pre-releases (e.g. `1.2.0rc1`) are published under their own tag only and
never as `latest`.
