package com.zettab.ahms.identity;

/** A role to give a user. {@code restricted} roles manage roles, so only someone with {@code role.manage} gives them. */
public record AssignableRoleView(long id, String code, String name, boolean restricted) {
}
