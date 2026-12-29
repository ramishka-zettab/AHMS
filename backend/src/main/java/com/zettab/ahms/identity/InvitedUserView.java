package com.zettab.ahms.identity;

import com.zettab.ahms.identity.auth.ResetLinkView;

/** A user with the one-time link to hand to them, shown this once. */
public record InvitedUserView(UserView user, ResetLinkView link) {
}
