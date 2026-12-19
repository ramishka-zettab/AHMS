# Negative-test template

Every endpoint needs three negative tests (AHMS-126). A test that only proves the happy path does not prove the permission check exists.

| # | Test | Expected |
|---|------|----------|
| 1 | No sign-in | 401, body code `UNAUTHORIZED`, message key `error.http.401` |
| 2 | Signed in, missing the permission key | 403, code `FORBIDDEN`, message key `error.http.403`, and one `ACCESS_REFUSED` audit row (reason `MISSING_PERMISSION`, the key, method, path without query string) |
| 3 | Signed in with the key, row or store outside the scope | 403 with reason `OUTSIDE_SCOPE`, or a list that does not contain the other scope's rows (see `ScopeSqlIT`) |

## Signing in from a test

Integration tests extend `PostgresIntegrationTest`, which registers `HeaderRequestAuthenticator` (test source tree only, never in production). It signs a request in from headers:

| Header | Meaning | Example |
|---|---|---|
| `X-Test-User` | user id; without it the request is not signed in | `probe-1` |
| `X-Test-Grants` | permission keys, `F` full or `L` limited | `pharmacy.dispense:F,patient.view:L` |
| `X-Test-Stores` | store location and level | `S1:FULL,S2:VIEW` |
| `X-Test-Wards` | ward ids | `W1,W2` |

## Copy-paste example

From `PermissionRefusalIT` (the endpoint under test needs `pharmacy.dispense`):

```java
private HttpResponse<String> get(String path, String user, String grants) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .header("X-Test-User", user);
    if (grants != null) {
        request.header("X-Test-Grants", grants);
    }
    return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
}

@Test
void missingPermissionIs403WithApiErrorShape() throws Exception {
    HttpResponse<String> response = get("/api/v1/probe/dispense", newUser(), "patient.view:F");
    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(response.body())
        .contains("\"code\":\"FORBIDDEN\"")
        .contains("\"messageKey\":\"error.http.403\"");
}

@Test
void missingPermissionWritesAnAuditRow() throws Exception {
    String user = newUser();
    get("/api/v1/probe/dispense", user, "patient.view:F");
    assertThat(refusalDetails(user)).hasSize(1);   // action ACCESS_REFUSED, entity api, details name the key
}
```

For test 1, send the request without `X-Test-User`: the response is 401 (`SecurityChainIT.apiPathWithoutSignInIs401InApiErrorShape`).

## Rules for new endpoints

- Put `@PreAuthorize("hasPermission(null, '<key>')")` on the method or the class. `EndpointGuardArchTest` fails the build otherwise, and also when the expression is anything other than exactly one `hasPermission(null, '<key>')` (so `permitAll()` or an `or` branch is rejected). A deliberately open endpoint needs `@PublicEndpoint`. The key must exist in `core.permission` (`PermissionKeysExistIT`).
- Filter scoped data with `ScopeSql`, never by hand (see [data-scope.md](../security/data-scope.md#how-it-is-enforced)).
- Use keys, never role names, in the test grants.
