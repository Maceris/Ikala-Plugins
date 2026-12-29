package com.ikalagaming.factory.server;

import com.ikalagaming.factory.auth.LotomationKeys;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.ServerHello;
import com.ikalagaming.factory.networking.request.serverbound.ChatSend;
import com.ikalagaming.factory.networking.request.serverbound.CreativeItems;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.networking.request.serverbound.ServerBoundRequestHandler;
import com.ikalagaming.factory.networking.request.serverbound.SetHotbarSlot;
import com.ikalagaming.factory.networking.request.serverbound.SetLook;
import com.ikalagaming.factory.networking.request.serverbound.SignIn;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.save.Registration;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.networking.Connection;
import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.PlayerProof;
import com.ikalagaming.networking.auth.ServerSignIn;
import com.ikalagaming.networking.auth.SignInException;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * The server's end of one client's connection. Requests arrive on whatever thread the client sent
 * them from, and are handled on the world's tick thread, so the world is only ever changed there.
 */
@Slf4j
final class ServerSession implements ServerBoundRequestHandler {

    /** The world the client joins. */
    private final ServerWorld world;

    /** Sends requests to the client; set once the connection is made. */
    private volatile Connection<Request> toClient;

    /** The client's player, once it has joined. Tick thread only. */
    private ServerPlayer player;

    /** Whether the client is in this process: single player, which can be the save's owner. */
    private final boolean local;

    /** Checks who the client is, or null before its {@code Hello}. Tick thread only. */
    private ServerSignIn signIn;

    /** Whether the client was turned away, so nothing more is handled. Tick thread only. */
    private boolean refused;

    /**
     * A session for one client.
     *
     * @param world The world the client joins.
     * @param local Whether the client is in this process.
     */
    ServerSession(@NonNull ServerWorld world, boolean local) {
        this.world = world;
        this.local = local;
    }

    /**
     * Set how to reach the client.
     *
     * @param connection Sends requests to the client.
     */
    void setConnection(@NonNull Connection<Request> connection) {
        toClient = connection;
    }

    @Override
    public void process(@NonNull Request request) {
        world.post(() -> request.handleUsing(this));
    }

    /** The client left: its player leaves the world, on the tick thread. */
    void leave() {
        world.post(
                () -> {
                    if (player != null) {
                        world.leave(player);
                        player = null;
                    }
                });
    }

    @Override
    public void handle(@NonNull Hello request) {
        if (refused || signIn != null) {
            return;
        }
        try {
            signIn =
                    new ServerSignIn(
                            LotomationKeys.GAME,
                            world.getAccess().host(),
                            request.getClientNonce());
        } catch (SignInException e) {
            refuse("The greeting was malformed");
            return;
        }
        final HostProof proof = signIn.proof();
        toClient.send(
                new ServerHello(
                        proof.serverId(), proof.hostKey(), proof.serverNonce(), proof.signature()));
    }

    @Override
    public void handle(@NonNull SignIn request) {
        if (refused) {
            return;
        }
        if (player != null) {
            log.warn("{} tried to sign in twice", player.getName());
            return;
        }
        if (signIn == null) {
            refuse("Sign in after saying hello");
            return;
        }
        final String username = request.getUsername();
        final byte[] publicKey;
        try {
            publicKey =
                    signIn.verify(
                            new PlayerProof(
                                    username, request.getPublicKey(), request.getSignature()));
        } catch (SignInException e) {
            refuse(
                    e.getReason() == SignInException.Reason.MALFORMED
                            ? "The sign-in was malformed"
                            : "The sign-in's signature didn't check out");
            return;
        }
        final ServerWorld.Access access = world.getAccess();
        final Accounts accounts = access.accounts();
        Optional<Accounts.Account> account = accounts.byKey(publicKey);
        if (account.isEmpty()) {
            account = register(access, username, publicKey);
            if (account.isEmpty()) {
                return;
            }
        }
        final Accounts.Account found = account.get();
        if (found.banned()) {
            refuse("You are banned from this server");
            return;
        }
        if (found.pending()) {
            refuse("Your request to join is waiting for an operator to accept it");
            log.info(
                    "{} is still waiting to be accepted; an operator can accept them with"
                            + " /accept {}",
                    found.username(),
                    found.username());
            return;
        }
        if (world.player(found.id()) != null) {
            refuse("You are already playing on this server");
            return;
        }
        player = world.join(found, toClient);
    }

    /**
     * Make an account for a new key, as the save's registration policy allows. The first player in
     * a single-player save becomes its owner.
     *
     * @param access Who can sign in.
     * @param username The name they asked for.
     * @param publicKey Their key.
     * @return The account, or empty if they were turned away.
     */
    private Optional<Accounts.Account> register(
            @NonNull ServerWorld.Access access,
            @NonNull String username,
            byte @NonNull [] publicKey) {
        final Accounts accounts = access.accounts();
        if (!Accounts.isValidUsername(username)) {
            refuse("Usernames are 3 to 16 letters, digits or underscores");
            return Optional.empty();
        }
        if (accounts.byName(username).isPresent()) {
            refuse("Someone else already has the name " + username + " on this server");
            return Optional.empty();
        }
        final boolean owner = local && !accounts.hasOwner();
        final boolean pending = !owner && access.registration() != Registration.OPEN;
        final Accounts.Account made;
        try {
            made =
                    accounts.register(
                            username,
                            publicKey,
                            owner ? Accounts.Role.OWNER : Accounts.Role.PLAYER,
                            pending,
                            Clock.systemUTC());
        } catch (IllegalArgumentException e) {
            refuse(e.getMessage());
            return Optional.empty();
        }
        if (owner) {
            log.info("{} registered as the owner of this save", username);
        } else if (pending) {
            log.info(
                    "{} asks to join; an operator can accept them with /accept {}",
                    username,
                    username);
        } else {
            log.info("{} registered", username);
        }
        return Optional.of(made);
    }

    /**
     * Turn the client away, telling it why.
     *
     * @param reason Why, to show the player.
     */
    private void refuse(@NonNull String reason) {
        refused = true;
        log.info("Turned a client away: {}", reason);
        toClient.send(new Disconnect(reason));
    }

    @Override
    public void handle(@NonNull ChatSend request) {
        if (player == null || request.getText() == null) {
            return;
        }
        final String text = request.getText();
        world.chat(
                player,
                text.length() > ChatSend.MAX_LENGTH
                        ? text.substring(0, ChatSend.MAX_LENGTH)
                        : text);
    }

    @Override
    public void handle(@NonNull SetLook request) {
        if (player == null) {
            return;
        }
        final String design = request.getDesign() == null ? "" : request.getDesign();
        if (design.length() > Appearance.MAX_LOOK_CHARS) {
            log.info(
                    "{} sent a look of {} characters, over {}; ignored",
                    player.getName(),
                    design.length(),
                    Appearance.MAX_LOOK_CHARS);
            return;
        }
        world.setAppearance(player, world.appearance(player).withLook(design));
    }

    @Override
    public void handle(@NonNull SetHotbarSlot request) {
        if (player == null) {
            return;
        }
        final String item = request.getItem() == null ? "" : request.getItem();
        if (!world.setHotbarSlot(player, request.getSlot(), item)) {
            log.debug(
                    "{} pointed hotbar slot {} at {}, which isn't there",
                    player.getName(),
                    request.getSlot(),
                    item);
        }
    }

    @Override
    public void handle(@NonNull CreativeItems request) {
        if (player == null || request.getItem() == null) {
            return;
        }
        world.creativeItems(player, request.getItem(), request.getCount());
    }

    @Override
    public void handle(@NonNull PlayerInputs request) {
        if (player == null) {
            return;
        }
        if (request.getSentNanos() != 0 && request.getSentNanos() - player.echoNanos > 0) {
            player.echoNanos = request.getSentNanos();
            player.echoReceivedNanos = System.nanoTime();
        }
        final List<PlayerInput> inputs = request.inputs();
        final long next = world.getFrames();
        for (int i = 0; i < inputs.size(); ++i) {
            player.inputs.offer(next, request.getFirstFrame() + i, inputs.get(i).sanitized());
        }
    }
}
