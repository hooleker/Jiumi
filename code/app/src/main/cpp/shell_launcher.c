// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/capability.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <unistd.h>

enum { SHELL_ID = 2000, INET_GROUP = 3003, MAX_SHELL_GROUPS = 1024 };
static const char SHELL_SELINUX_CONTEXT[] = "u:r:shell:s0";
// The Android ADB shell's supplementary groups, including inet for network access.
static const gid_t shell_groups[] = {
    1004, 1007, 1011, 1015, 1028, 1078, 1079, 3001, 3002, INET_GROUP, 3006, 3009, 3011, 3012,
};
enum { SHELL_GROUP_COUNT = sizeof(shell_groups) / sizeof(shell_groups[0]) };

static bool is_safe_dirname(const char *name) {
    if (name == NULL || name[0] == '\0' || name[0] == '.') return false;
    size_t len = 0;
    for (const char *p = name; *p != '\0'; p++) {
        unsigned char c = (unsigned char) *p;
        if (!(isalnum(c) || c == '_' || c == '.')) return false;
        if (c == '.' && p[1] == '.') return false;
        if (++len > 255) return false;
    }
    return true;
}

/* Safely ensure /data/local/tmp/<dirname> and direct regular files owned by root are handed to
 * uid 2000 without following any symlinks. */
static bool prepare_probe_dir_as_root(const char *dirname) {
    if (!is_safe_dirname(dirname)) return false;
    int tmp_fd = open("/data/local/tmp", O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (tmp_fd < 0) return false;
    if (mkdirat(tmp_fd, dirname, 0700) != 0 && errno != EEXIST) {
        close(tmp_fd);
        return false;
    }
    int dir_fd = openat(tmp_fd, dirname, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    close(tmp_fd);
    if (dir_fd < 0) return false;
    struct stat st;
    if (fstat(dir_fd, &st) != 0 || !S_ISDIR(st.st_mode) ||
        (st.st_uid != 0 && st.st_uid != SHELL_ID)) {
        close(dir_fd);
        return false;
    }
    if (fchown(dir_fd, SHELL_ID, SHELL_ID) != 0 || fchmod(dir_fd, 0700) != 0) {
        close(dir_fd);
        return false;
    }
    int dup_fd = dup(dir_fd);
    if (dup_fd >= 0) {
        DIR *dir = fdopendir(dup_fd);
        if (dir == NULL) {
            close(dup_fd);
        } else {
            struct dirent *entry;
            while ((entry = readdir(dir)) != NULL) {
                if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) continue;
                int file_fd = openat(dir_fd, entry->d_name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC);
                if (file_fd < 0) continue;
                struct stat fst;
                if (fstat(file_fd, &fst) == 0 && S_ISREG(fst.st_mode) && fst.st_uid == 0) {
                    (void) fchown(file_fd, SHELL_ID, SHELL_ID);
                }
                close(file_fd);
            }
            closedir(dir);
        }
    }
    close(dir_fd);
    return true;
}

static void drop_bounding_caps(void) {
    for (int cap = 0; prctl(PR_CAPBSET_READ, cap, 0, 0, 0) >= 0; cap++) {
        (void) prctl(PR_CAPBSET_DROP, cap, 0, 0, 0);
    }
}

static void request_shell_exec_context(void) {
    int fd = open("/proc/self/attr/exec", O_WRONLY | O_CLOEXEC);
    if (fd >= 0) {
        (void) write(fd, SHELL_SELINUX_CONTEXT, sizeof(SHELL_SELINUX_CONTEXT) - 1);
        close(fd);
    }
}

static bool has_shell_groups(void) {
    // Query the actual group count dynamically: Android 17 and OEM builds can assign additional
    // non-root supplementary groups beyond the AOSP baseline.
    int count = getgroups(0, NULL);
    if (count <= 0 || count > MAX_SHELL_GROUPS) return false;
    gid_t *groups = calloc((size_t) count, sizeof(gid_t));
    if (groups == NULL) return false;
    int actual = getgroups(count, groups);
    bool has_inet = false;
    bool has_root_group = false;
    for (int i = 0; i < actual; i++) {
        if (groups[i] == 0) {
            has_root_group = true;
            break;
        }
        if (groups[i] == INET_GROUP) has_inet = true;
    }
    free(groups);
    return actual > 0 && !has_root_group && has_inet;
}

static bool has_shell_ids(void) {
    uid_t real_uid, effective_uid, saved_uid;
    gid_t real_gid, effective_gid, saved_gid;
    return getresuid(&real_uid, &effective_uid, &saved_uid) == 0 &&
           getresgid(&real_gid, &effective_gid, &saved_gid) == 0 &&
           real_uid == SHELL_ID && effective_uid == SHELL_ID && saved_uid == SHELL_ID &&
           real_gid == SHELL_ID && effective_gid == SHELL_ID && saved_gid == SHELL_ID;
}

int main(int argc, char **argv) {
    const char *prepare_dir = NULL;
    const char *command = NULL;
    if (argc == 2) {
        command = argv[1];
    } else if (argc == 4 && strcmp(argv[1], "--prepare") == 0) {
        prepare_dir = argv[2];
        command = argv[3];
    } else {
        return 1;
    }
    if (geteuid() == 0) {
        if (prepare_dir != NULL && !prepare_probe_dir_as_root(prepare_dir)) {
            fputs("jiumi shell: refused unsafe probe directory\n", stderr);
            return 1;
        }
        request_shell_exec_context();
        drop_bounding_caps();
        if (setgroups(SHELL_GROUP_COUNT, shell_groups) != 0 ||
            setresgid(SHELL_ID, SHELL_ID, SHELL_ID) != 0 ||
            setresuid(SHELL_ID, SHELL_ID, SHELL_ID) != 0) {
            perror("jiumi shell: switch identity");
            return 1;
        }
    }
    if (!has_shell_ids() || !has_shell_groups()) {
        fputs("jiumi shell: unexpected user or groups\n", stderr);
        return 1;
    }

    // Clear permitted, effective and inheritable capabilities. Clearing the permitted and inheritable
    // sets also clears ambient capabilities. No-new-privileges is not set: the ADB shell has no such
    // flag, and with it SELinux refuses the domain changes the shell makes, such as into perfetto's for
    // call tracing.
    struct __user_cap_header_struct header = { .version = _LINUX_CAPABILITY_VERSION_3 };
    struct __user_cap_data_struct current_caps[_LINUX_CAPABILITY_U32S_3] = {0};
    struct __user_cap_data_struct empty_caps[_LINUX_CAPABILITY_U32S_3] = {0};
    bool has_caps = true;
    if (capget(&header, current_caps) == 0) {
        has_caps = false;
        for (size_t i = 0; i < _LINUX_CAPABILITY_U32S_3; i++) {
            if (current_caps[i].effective != 0 ||
                current_caps[i].permitted != 0 ||
                current_caps[i].inheritable != 0) {
                has_caps = true;
                break;
            }
        }
    }
    if (has_caps && capset(&header, empty_caps) != 0) {
        perror("jiumi shell: drop privileges");
        return 1;
    }
    execl("/system/bin/sh", "sh", "-c", command, (char *) NULL);
    perror("jiumi shell: start shell");
    return 1;
}
