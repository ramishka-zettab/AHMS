import { ref } from 'vue'

/** The header search hands its text to the patient list here, so names and numbers never go into a URL. */
export const searchTerm = ref('')
