obj-m += smcprobe.o
# vendor flag mix per docs/SMCPROBE_TZ_FINDINGS.md: guarded module text pages
# need BTI landing pads + PAC + shadow call stack, else first indirect call hangs.
ccflags-y += -mbranch-protection=pac-ret+leaf+bti -fsanitize=shadow-call-stack