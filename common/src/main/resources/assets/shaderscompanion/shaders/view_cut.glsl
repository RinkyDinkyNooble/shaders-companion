// The cut plane of the cube and mirror views, for their fragment shaders: goes in after their #version line
// (Shaders.source), with SURFACE_MARGIN defined (ViewProgram)

uniform vec4 u_ClipPlane; // in front of it where dot(xyz, position) + w >= 0; (0, 0, 0, 1) for a view without one

// Whether a view leaves out a point of a surface. Surfaces that cross the cut plane are drawn up to the plane itself, so
// what touches a mirror meets its reflection; those that lie along it only from SURFACE_MARGIN in front of it, which
// leaves out the mirror's own surface.
bool cutAway(vec3 position, vec3 normal) {
    float margin = abs(dot(u_ClipPlane.xyz, normal)) < 0.5 ? 0.0 : SURFACE_MARGIN;
    return dot(u_ClipPlane.xyz, position) + u_ClipPlane.w < margin;
}
