/* SyncTube protocol. Every message is JSON with a type field.
 * hello: client identifies as laptop or phone. state: playback snapshot.
 * video: current YouTube video ID. play/pause: playback command.
 * seek: absolute playback time. drift: laptop time for phone correction.
 * ping/pong: connection keepalive. snapshot includes videoId, time, playing,
 * muted, sentAt; sentAt lets a reconnecting phone advance a playing snapshot.
 */
const TYPES = Object.freeze({ HELLO:'hello', STATE:'state', VIDEO:'video', PLAY:'play', PAUSE:'pause', SEEK:'seek', DRIFT:'drift', PING:'ping', PONG:'pong' });
if (typeof module !== 'undefined') module.exports = { TYPES };
