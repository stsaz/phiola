/** phiola: utility functions
2023, Simon Zolin */

#pragma once

/** Compare and, if equal, set new value */
#define FF_CAS(var, old, _new) \
do { \
	if (var == old) \
		var = _new; \
} while (0)


struct memarea {
	uint size, cap4;
	char area[0];
};

static inline void memarea_init(struct memarea *m, uint cap)
{
	m->cap4 = cap / 4;
}

static inline void* memarea_alloc(struct memarea *m, uint n)
{
	FF_ASSERT(!(n % 4));
	uint cap = m->cap4 * 4;
	if (m->size + n > cap)
		return ffmem_calloc(1, n);

	void *p = m->area + m->size;
	m->size += n;
	return p;
}

static inline void memarea_free(struct memarea *m, void *ptr)
{
	uint cap = m->cap4 * 4;
	if ((char*)ptr >= m->area
		&& (char*)ptr < m->area + cap)
		return;

	ffmem_free(ptr);
}


#include <ffbase/stringz.h>

static inline char* ffsz_dup_safe(const char *s)
{
	return (s) ? ffsz_dup(s) : NULL;
}

static inline int ffsz_eq_safe(const char *s1, const char *s2)
{
	return ((!s1 && !s2)
		|| (s1 && s2 && ffsz_eq(s1, s2)));
}

static inline int ffbit_test_array32(const uint *ar, uint bit)
{
	return ffbit_test32(&ar[bit / 32], bit % 32);
}


/** Process input string of the format "...text...$var...text...".
out: either text chunk or variable name */
static inline int ffstr_var_next(ffstr *in, ffstr *out, char c)
{
	if (in->ptr[0] != c) {
		ffssize pos = ffstr_findchar(in, c);
		if (pos < 0)
			pos = in->len;
		ffstr_set(out, in->ptr, pos);
		ffstr_shift(in, pos);
		return 't';
	}

	ffstr_shift(in, 1);
	ffssize i = ffs_skip_ranges(in->ptr, in->len, "\x30\x39\x41\x5a\x5f\x5f\x61\x7a", 8); // "0-9A-Z_a-z"
	if (i < 0)
		i = in->len;
	ffstr_set(out, in->ptr - 1, i + 1);
	ffstr_shift(in, i);
	return 'v';
}


struct map_sz_vptr {
	char key[16];
	const void *val;
};
static inline const void* map_sz_vptr_find(const struct map_sz_vptr *m, const char *name)
{
	for (ffsize i = 0;  m[i].key[0] != '\0';  i++) {
		if (ffsz_eq(m[i].key, name))
			return m[i].val;
	}
	return NULL;
}
static inline const void* map_sz_vptr_findz2(const struct map_sz_vptr *m, ffsize n, const char *name)
{
	ffssize i = ffcharr_find_sorted_padding(m, n, sizeof(m->key), sizeof(m->val), name, ffsz_len(name));
	if (i < 0)
		return NULL;
	return m[i].val;
}
static inline const void* map_sz_vptr_findstr(const struct map_sz_vptr *m, ffsize n, ffstr name)
{
	ffssize i = ffcharr_find_sorted_padding(m, n, sizeof(m->key), sizeof(m->val), name.ptr, name.len);
	if (i < 0)
		return NULL;
	return m[i].val;
}


struct map_sz24_vptr {
	char key[24];
	const void *val;
};
static inline const void* map_sz24_vptr_findstr(const struct map_sz24_vptr *m, ffsize n, ffstr name)
{
	ffssize i = ffcharr_find_sorted_padding(m, n, sizeof(m->key), sizeof(m->val), name.ptr, name.len);
	if (i < 0)
		return NULL;
	return m[i].val;
}


static inline int url_checkz(const char *s)
{
	return (ffsz_matchz(s, "http://")
		|| ffsz_matchz(s, "https://"));
}


#include <ffsys/path.h>
static inline void ffpath_split3_str(ffstr fullname, ffstr *path, ffstr *name, ffstr *ext)
{
	ffstr nm;
	ffpath_splitpath_str(fullname, path, &nm);
	ffpath_splitname_str(nm, name, ext);
}

/** Treat ".ext" file name as just an extension without a name */
static inline void ffpath_split3_output(ffstr fullname, ffstr *path, ffstr *name, ffstr *ext)
{
	ffstr nm;
	ffpath_splitpath_str(fullname, path, &nm);
	ffstr_rsplitby(&nm, '.', name, ext);
}

/** Replace uncommon/invalid characters in file name component
Return N bytes written */
static inline ffsize ffpath_makename(char *dst, ffsize dstcap, ffstr src, char replace_char, const uint *char_bitmask)
{
	ffstr_skipchar(&src, ' ');
	ffstr_rskipchar(&src, ' ');
	ffsize len = ffmin(src.len, dstcap);

	for (ffsize i = 0;  i < len;  i++) {
		dst[i] = src.ptr[i];
		if (!ffbit_test_array32(char_bitmask, (ffbyte)src.ptr[i]))
			dst[i] = replace_char;
	}
	return len;
}

/** Return TRUE if 'parent' is a parent directory of 'file'.
Both paths must be normalized. */
static inline int path_isparent(ffstr parent, ffstr file)
{
	return (file.len > parent.len && ffpath_slash(file.ptr[parent.len])
		&& ffstr_match2(&file, &parent));
}

#ifdef FF_WIN

#define PATH_SLASH  "\\"

/*
"c:\dir1\dir2" -> "c:\dir1"
"c:\dir" -> "c:\"
*/
static inline ffstr path_parent(ffstr path)
{
	FF_ASSERT(path.len);
	ffstr parent;
	ffpath_splitpath_str(path, &parent, NULL);

	int letter = path.ptr[0] | 0x20;
	if (parent.len == 2
		&& letter >= 'a' && letter <= 'z'
		&& path.ptr[1] == ':')
		parent.len++; /* "c:" -> "c:\" */

	return parent;
}

#else

#define PATH_SLASH  "/"

/** Get parent directory.
e.g.:
	/dir1/dir2 -> /dir1
	/dir -> /
*/
static inline ffstr path_parent(ffstr path)
{
	FF_ASSERT(path.len);
	ffstr parent;
	ffpath_splitpath_str(path, &parent, NULL);
	if (!parent.len)
		ffstr_setz(&parent, "/");
	return parent;
}

#endif

/** Join two path components.
Return newly allocated string; free with ffmem_free(). */
static inline char* path_join(const char *pathz, const char *add, size_t add_len)
{
	ffssize n = ffsz_len(pathz) + 1 + add_len + 2; // 2 more bytes for last slash and null
	char *s = (char*)ffmem_alloc(n);
	const char *slash = (ffpath_isroot(pathz, ffsz_len(pathz))) ? "" : PATH_SLASH;
	ffs_format(s, n, "%s%s%.*s%Z"
		, pathz, slash, add_len, add);
	return s;
}


/** Return bits/sec. */
#define bitrate_compute(bytes, samples, rate) \
	FFINT_DIVSAFE((uint64)(bytes) * 8 * (rate), samples)

#define samples_to_msec(samples, rate)   ((uint64)(samples) * 1000 / (rate))
#define msec_to_samples(time_ms, rate)   ((uint64)(time_ms) * (rate) / 1000)
#define bytes_to_msec_af(n, af)   ((uint64)(n) / (((af)->format & 0xff) / 8) / (af)->channels * 1000 / (af)->rate)
#define msec_to_bytes_af(msec, af)   ((uint64)(msec) * (af)->rate * (((af)->format & 0xff) / 8) * (af)->channels / 1000)
#define msec_to_bytes_kbps(msec, kbps)   ((uint64)(msec) * (kbps) / 8 * 1024 / 1000)

/** bits per sample */
#define pcm_bits(format)  ((format) & 0xff)

/** Get size of 1 sample (in bytes). */
#define pcm_size(format, channels)  (pcm_bits(format) / 8 * (channels))
#define pcm_size1(f)  pcm_size((f)->format, (f)->channels)

#define phi_af_size(af)  (((af)->format & 0xff) / 8 * (af)->channels)
#define phi_af_bits(af)  ((af)->format & 0xff)

static inline void phi_af_update(struct phi_af *dst, const struct phi_af *src)
{
	if (src->format)
		dst->format = src->format;
	if (src->rate)
		dst->rate = src->rate;
	if (src->channels)
		dst->channels = src->channels;
}

/** Apply byte-offset to each channel of non-interleaved PCM data. */
static inline void pcm_ni_off(void *dst[8], void **src, uint channels, size_t offset)
{
	for (uint i = 0;  i < channels;  i++) {
		dst[i] = (char*)src[i] + offset;
	}
}

/* gain = 10 ^ (db / 20) */
#define db_gain(db)  pow(10, (double)(db) / 20)
#define gain_db(gain)  (log10(gain) * 20)


#include <ffbase/lock.h>

#define META_LEN(m)  ((m)->data[0])

#define meta_zero(m)  ffmem_zero_obj(m)

static inline void qe_copy(struct phi_queue_entry *dst, const struct phi_queue_entry *src, const phi_meta_if *metaif)
{
	dst->url = src->url;
	dst->length_sec = src->length_sec;
	dst->seek_cdframes = src->seek_cdframes;
	dst->until_cdframes = src->until_cdframes;
	dst->meta_priority = src->meta_priority;
	metaif->copy(&dst->meta, &src->meta, 0);
}


struct filter_map {
	char name[23];
	ffbyte use;
	const phi_filter *iface;
};

#define FM_END  "\x01"

/** Add multiple filters to track's chain; resolve filters dynamically from their names */
static inline int trk_add_filters(const phi_core *core, phi_track *t, struct filter_map *m, struct filter_map *gm)
{
	for (uint i = 0;  m[i].name[0] != 0x01;  i++) {
		if (m[i].use) {
			if (!m[i].iface) {
				// Resolve the filter interface
				if (!(m[i].iface = (phi_filter*)core->mod(m[i].name)))
					return -1;
				gm[i].iface = m[i].iface;
			}
			if (!core->track->filter(t, m[i].iface, 0))
				return -1;
		}
	}
	return 0;
}


#include <ffsys/file.h>

static inline int file_copydata(fffd src, ffuint64 offsrc, fffd dst, ffuint64 offdst, ffuint64 size)
{
	int rc = -1, r;
	ffvec v = {};
	ffvec_alloc(&v, 8*1024*1024, 1);

	while (size != 0) {
		if (0 >= (r = fffile_readat(src, v.ptr, ffmin(size, v.cap), offsrc)))
			goto end;
		offsrc += r;
		if (0 > (r = fffile_writeat(dst, v.ptr, r, offdst)))
			goto end;
		offdst += r;
		size -= r;
	}

	rc = 0;

end:
	ffvec_free(&v);
	return rc;
}

static inline int fffile_readwhole_add(const char *fn, ffvec *dst, ffuint64 limit)
{
	fffd f;
	if (FFFILE_NULL == (f = fffile_open(fn, FFFILE_READONLY)))
		return -1;

	int r = -1;
	ffuint64 sz = fffile_size(f);
	if (sz > limit)
		goto end; // user's limit is reached

#ifndef FF_64
	if (sz > 0xffffffff)
		goto end; // too large file for 32-bit system
#endif

	if (NULL == ffvec_growT(dst, sz+1, char))
		goto end;

	if (sz != (ffsize)fffile_read(f, (char*)dst->ptr + dst->len, sz))
		goto end;

	dst->len += sz;
	r = 0;

end:
	fffile_close(f);
	return r;
}
