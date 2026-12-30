#include "rnnoise.h"
static float samples[480];
static DenoiseState *state;
float* init(void) { if(!state) state=rnnoise_create(); else rnnoise_init(state); return samples; }
float process(void) { return rnnoise_process_frame(state,samples,samples); }
