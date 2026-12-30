import { createAppHttpClient } from '../config'

/** Changes the signed-in user's own password. The server ends their other sessions. */
export async function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  await createAppHttpClient().post('/api/v1/account/password', { currentPassword, newPassword })
}
