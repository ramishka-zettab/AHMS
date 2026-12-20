import defaultsSql from '../../../backend/src/main/resources/db/migration/R__core_role_defaults.sql?raw'

/**
 * The permission keys each default role gets, read from the same Flyway script that seeds the database,
 * so the role tests cannot drift from what the backend really grants.
 */
export function defaultRoleGrants(): Record<string, string[]> {
  const grants: Record<string, string[]> = {}
  for (const match of defaultsSql.matchAll(
    /\('([A-Z0-9_]+)',\s*'([a-z0-9.]+)',\s*(?:true|false)\)/g,
  )) {
    const [, role, key] = match
    ;(grants[role!] ??= []).push(key!)
  }
  return grants
}
