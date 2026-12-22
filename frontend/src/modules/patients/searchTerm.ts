import { ref } from 'vue'

/**
 * The header search hands its text to the patient list here, so names and numbers never go into a URL. The list takes
 * it once and sets null, so nothing is left for the next user of a shared computer.
 */
export const searchTerm = ref<string | null>(null)
