// smcprobe: issue arbitrary ARM SMC calls from the rooted kernel and report results.
// Raw mode:   write "FN A0 A1 A2 A3" (hex) -> x0=FN, x1..x4=A0..A3 (legacy channel test).
// SMCCC mode: write "E T C O S N A0..A7" (all hex), matching qcom_scm-smc.c's
//   __scm_smc_call convention:
//     T call type bit (0=std, 1=fast), C convention (0=SMC_32, 1=SMC_64),
//     O owner, S svc, N cmd -> x0 = ARM_SMCCC_CALL_VAL(T,C,O,(S<<8)|N)
//     buffer mode always on: x1 = PA of a zeroed page | N (low nibble = arg count),
//     register args in x2..x5; N>4 -> extended le64 buffer (args from A3) PA in x5.
//   Read returns id, status, x1..x3 and the shared page's first 4 words.
#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/proc_fs.h>
#include <linux/seq_file.h>
#include <linux/uaccess.h>
#include <linux/arm-smccc.h>
#include <linux/gfp.h>
#include <linux/mm.h>

#define SMC_N_REG_ARGS 4

struct smc_res { unsigned long a0, a1, a2, a3; };

static inline void smc_invoke(unsigned long r0, unsigned long r1, unsigned long r2,
			      unsigned long r3, unsigned long r4, unsigned long r5,
			      struct smc_res *res)
{
	register unsigned long x0 asm("x0") = r0;
	register unsigned long x1 asm("x1") = r1;
	register unsigned long x2 asm("x2") = r2;
	register unsigned long x3 asm("x3") = r3;
	register unsigned long x4 asm("x4") = r4;
	register unsigned long x5 asm("x5") = r5;

	asm volatile("smc #0"
		     : "+r"(x0), "+r"(x1), "+r"(x2), "+r"(x3), "+r"(x4), "+r"(x5)
		     :
		     : "memory");
	res->a0 = x0; res->a1 = x1; res->a2 = x2; res->a3 = x3;
}

static char last[256] = "none\n";
static struct proc_dir_entry *pde;

static ssize_t smc_write(struct file *f, const char __user *u, size_t n, loff_t *off)
{
	char k[224];
	unsigned long arr[8] = {0};
	unsigned long t, c, o, s, nm, nargs, i;
	struct smc_res res;
	struct page *pg, *xpg = NULL;
	void *va, *xva = NULL;
	unsigned long id, x1, x5 = 0;
	const unsigned long *w;

	if (n >= sizeof(k))
		n = sizeof(k) - 1;
	if (copy_from_user(k, u, n))
		return -EFAULT;
	k[n] = 0;

	if (k[0] == 'E') {
		if (sscanf(k + 1, "%lx %lx %lx %lx %lx %lx %lx %lx %lx %lx %lx",
			   &t, &c, &o, &s, &nm, &arr[0], &arr[1], &arr[2], &arr[3],
			   &arr[4], &arr[5]) < 5)
			return -EINVAL;
		nargs = nm & 0xf;
		id = ARM_SMCCC_CALL_VAL(t, c ? ARM_SMCCC_SMC_64 : ARM_SMCCC_SMC_32,
					o, ((s & 0xff) << 8) | (nm & 0xff));
		pg = alloc_pages(GFP_KERNEL, 0);
		if (!pg)
			return -ENOMEM;
		va = page_address(pg);
		memset(va, 0, PAGE_SIZE);
		x1 = page_to_phys(pg) | nargs;
		if (nargs > SMC_N_REG_ARGS) {
			xpg = alloc_pages(GFP_KERNEL, 0);
			if (!xpg) {
				__free_page(pg);
				return -ENOMEM;
			}
			xva = page_address(xpg);
			memset(xva, 0, PAGE_SIZE);
			for (i = SMC_N_REG_ARGS - 1; i < nargs && i < 8; i++)
				((__le64 *)xva)[i - (SMC_N_REG_ARGS - 1)] =
					cpu_to_le64(arr[i]);
			x5 = page_to_phys(xpg);
		}
		smc_invoke(id, x1, arr[0], arr[1], arr[2], arr[3], &res);
		w = va;
		snprintf(last, sizeof(last),
			 "id=%08lx st=%08lx x1=%08lx x2=%08lx x3=%08lx"
			 " buf=%016lx %016lx %016lx %016lx\n",
			 id, res.a0, res.a1, res.a2, res.a3,
			 w[0], w[1], w[2], w[3]);
		__free_page(pg);
		if (xpg)
			__free_page(xpg);
		pr_info("smcprobe: %s", last);
		return n;
	}

	{
		unsigned long fn;

		if (sscanf(k, "%lx %lx %lx %lx %lx", &fn, &arr[0], &arr[1], &arr[2],
			   &arr[3]) < 1)
			return -EINVAL;
		smc_invoke(fn, arr[0], arr[1], arr[2], arr[3], 0, &res);
		snprintf(last, sizeof(last), "fn=%08lx x0=%08lx x1=%08lx x2=%08lx x3=%08lx\n",
			 fn, res.a0, res.a1, res.a2, res.a3);
		pr_info("smcprobe: %s", last);
	}
	return n;
}

static int smc_open(struct inode *i, struct file *f) { return 0; }

static ssize_t smc_read(struct file *f, char __user *u, size_t n, loff_t *off)
{
	size_t l = strlen(last);
	if (*off >= l)
		return 0;
	if (n > l - *off)
		n = l - *off;
	if (copy_to_user(u, last + *off, n))
		return -EFAULT;
	*off += n;
	return n;
}

static const struct proc_ops ops = {
	.proc_read = smc_read,
	.proc_write = smc_write,
	.proc_open = smc_open,
};

static int __init smcprobe_init(void)
{
	pde = proc_create("smcprobe", 0644, NULL, &ops);
	if (!pde)
		return -ENOMEM;
	pr_info("smcprobe: loaded, write 'FN A0..A3' or 'E T C O S N A0..' to /proc/smcprobe\n");
	return 0;
}

static void __exit smcprobe_exit(void)
{
	proc_remove(pde);
}

module_init(smcprobe_init);
module_exit(smcprobe_exit);
MODULE_LICENSE("GPL");