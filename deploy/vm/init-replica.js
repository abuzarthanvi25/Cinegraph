// Run on VM1 localhost after all three native mongod processes are configured.
// Replace the placeholders with stable private DNS names or IP addresses.
const hosts = ['VM1_PRIVATE_HOST', 'VM2_PRIVATE_HOST', 'VM3_PRIVATE_HOST'];
if (hosts.some(h => h.includes('PRIVATE_HOST'))) throw new Error('Replace all three host placeholders first');
try {
  const status = rs.status();
  print('Replica set already initialized: ' + status.set);
} catch (error) {
  if (error.code !== 94) throw error;
  rs.initiate({_id:'rs0',members:hosts.map((host,i)=>({_id:i,host:host+':27017'}))});
}
