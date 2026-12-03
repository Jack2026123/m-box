package com.fongmi.android.tv.player.exo;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 3.72：按每次请求的地址分流——与 NB 清单同主机走带 Referer 的源，跨主机（子清单/分片）走去掉 Referer 的源。
 * 只在 ExoMediaSourceFactory 认出 NB getM3u8 时才装上；其他源根本不经过这里。
 * （仿 muse-build NbRefererDataSource v72 的思路，按 AVBox 结构接入：同包 NbReferer 判定，AVBox 自有 OkHttpDataSource 作上游。）
 */
final class NbRefererDataSource implements DataSource {

    static final class Factory implements DataSource.Factory {

        private final DataSource.Factory withReferer;
        private final DataSource.Factory withoutReferer;
        private final String manifestHost;

        Factory(DataSource.Factory withReferer, DataSource.Factory withoutReferer, String manifestHost) {
            this.withReferer = withReferer;
            this.withoutReferer = withoutReferer;
            this.manifestHost = manifestHost;
        }

        @Override
        public DataSource createDataSource() {
            return new NbRefererDataSource(withReferer.createDataSource(), withoutReferer.createDataSource(), manifestHost);
        }
    }

    private final DataSource withReferer;
    private final DataSource withoutReferer;
    private final String manifestHost;
    @Nullable
    private DataSource current;

    private NbRefererDataSource(DataSource withReferer, DataSource withoutReferer, String manifestHost) {
        this.withReferer = withReferer;
        this.withoutReferer = withoutReferer;
        this.manifestHost = manifestHost;
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        withReferer.addTransferListener(transferListener);
        withoutReferer.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        current = NbReferer.dropReferer(manifestHost, dataSpec.uri.toString()) ? withoutReferer : withReferer;
        return current.open(dataSpec);
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (current == null) throw new IOException("NbRefererDataSource not opened");
        return current.read(buffer, offset, length);
    }

    @Nullable
    @Override
    public Uri getUri() {
        return current == null ? null : current.getUri();
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return current == null ? Collections.emptyMap() : current.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        DataSource c = current;
        current = null;
        if (c != null) c.close();
    }
}
